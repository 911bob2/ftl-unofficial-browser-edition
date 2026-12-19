package xyz.znix.xftl.weapons

import org.jdom2.Element
import xyz.znix.xftl.Animations
import xyz.znix.xftl.Ship
import xyz.znix.xftl.drones.CombatDrone
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil

abstract class AbstractProjectileWeaponInstance(type: AbstractWeaponBlueprint, ship: Ship) :
    AbstractWeaponInstance(type, ship), IRoomTargetingWeapon, HsProjectileQueue {

    // The list of all the rooms to fire at. This is required since artillery
    // weapons and all enemy-fired weapons aim at different rooms for each shot.
    protected val targets = ArrayList<Room>()

    // This isn't derived from the targets list, since after we fire our last
    // shot we have to keep running the firing animation until that ends.
    override var isFiring: Boolean = false

    // The number of shots we've fired on this firing cycle (from when the
    // user or AI selected the weapon to be fired until it stops shooting).
    // This is for charge weapon animations, NOT for chain weapons.
    private var shotsFired: Int = 0

    // This is the value of chainCount before it was incremented as
    // weapon started firing.
    private var firingChainCount: Int = 0

    private var firingAnimationTimer: Float = 0f
    protected var waitingToFireAt: Room? = null

    // To support weapons that fire multiple shots per charge (assuming
    // a mod adds one), we have to divide out the number of shots to get
    // the index of the charge we're currently on.
    private val chargeIndex: Int get() = shotsFired / hsNumShots

    private val fireAnimationFrame: Int
        get() {
            require(isFiring)

            // firingAnimationTimer resets for each shot, so we have to add
            // an extra offset to get the time in the sequence for charger weapons.
            val time = firingAnimationTimer + (chargeIndex + hsAnimChargeOffset) * shotFireTime

            return animation.fireIndex(time, totalAnimationTime)
        }

    private val totalAnimationTime: Float get() = fireTime

    /**
     * WeaponAnimation::SetFireTime's time: the frames from the charged one to the end of the launcher animation take
     * it. ProjectileFactory's constructor (1.6.14 0x40bff0) sets 0.25 s for lasers, missiles and bursts and 1 s for
     * a weapon with more than one charge level; Hyperspace `<fireTime>` replaces it.
     */
    internal var fireTime: Float = type.hs?.fireTime?.takeIf { it != 0f }
        ?: if ((type.chargeLevels ?: 1) > 1) 1f else Animations.PROJECTILE_WEAPON_FIRE_TIME

    /**
     * The time of one shot's segment: WeaponAnimation::Update splits the frames after the charged one into
     * iChargeLevels segments of (frames - charged) / iChargeLevels frames (integer division); a single-charge weapon
     * plays them all per shot.
     */
    internal val shotFireTime: Float
        get() {
            if (maxTotalCharges <= 1) return fireTime
            val span = animation.length - animation.chargedFrame
            if (span <= 0) return fireTime
            return fireTime * (span / maxTotalCharges) / span
        }

    internal var entryAngle: Float = 0f

    /**
     * Hyperspace `<simultaneousFire>` (CustomWeapons.cpp ProjectileFactory::GetProjectile / WeaponAnimation::StartFire):
     * the whole volley leaves on the first shot's fire frame, from that shot's position (the charge-flak offset fix),
     * and a charge weapon's animation starts at the segment of its last charge (iChargedFrame + chargeLength *
     * boostLevel). [hsAnimChargeOffset] is that jump, in charges.
     */
    private val hsSimultaneousFire: Boolean get() = xyz.znix.xftl.hs.HS.active && type.hs?.simultaneousFire == true
    private var hsAnimChargeOffset: Int = 0

    /** The charges of the volley being fired (WeaponAnimation::boostLevel + 1 while it fires), 0 when idle. */
    var hsVolleyCharges: Int = 0
        private set

    /** Hyperspace ProjectileFactory::queuedProjectiles: the shots of the volley still to leave. */
    val hsQueuedShots: Int get() = if (hsQueueMode) hsQueue.size else targets.size + if (waitingToFireAt != null) 1 else 0

    /**
     * Hyperspace ProjectileFactory::queuedProjectiles (CustomWeapons.cpp Update rewrite): the volley's projectiles,
     * constructed in target order when the weapon fires and handed out from the back by [hsGetProjectile]. The
     * rooms in [targets] / [waitingToFireAt] only time the fire frames while this is in use.
     */
    override val hsQueue = ArrayList<AbstractProjectile>()
    override var hsFiredOnce: Boolean = false

    /** WeaponAnimation::bFireShot: set at a fire frame, consumed by the next GetProjectile (FireShot()). */
    private var hsFireShot = false
    internal val hsFireShotPending: Boolean get() = hsFireShot

    /** The fire animation's time past the charged frame (0 while idle): the Lua view of anim.tracker. */
    internal val hsFireSequenceTime: Float
        get() = if (!isFiring) 0f else firingAnimationTimer + (chargeIndex + hsAnimChargeOffset) * shotFireTime

    private val hsQueueMode: Boolean get() = xyz.znix.xftl.hs.HS.active

    /** Set when a volley is fired; the next [update] starts the fire animation without advancing it. */
    private var hsStartPending = false

    /** WeaponBlueprint::miniProjectiles size of a BURST launcher, 0 for everything else. */
    protected open val hsMiniCount: Int get() = 0

    // Where our shots leave the ship. None of this is serialised, since it's
    // worked out again each time we launch a shot: weapons can be dragged to
    // another slot, and the mount a shot leaves from is that of the slot the
    // weapon is in at that moment (ProjectileFactory::Update 0x40dc80 asks the
    // weapon's current mount for the fire location on every shot).
    // Artillery weapons aren't in a hardpoint, they're given the position.
    private var projectileSpawnPos: IPoint? = null
    private var projectileSpawnChargeOffset: IPoint = ConstPoint.ZERO
    private var artilleryOrigin: IPoint? = null

    override fun update(dt: Float, chargeTime: Float, canCharge: Boolean) {
        super.update(dt, chargeTime, canCharge)

        // We shouldn't need to check targets.isEmpty here, but do
        // so anyway just in case to avoid getting in a situation where
        // we haven't fired all of our shots.
        if (!isFiring && targets.isEmpty()) {
            // A volley still queued from a frame the weapon system could not take it (hsPreparedShotAllowed)
            if (hsFireShot && hsQueue.isNotEmpty() && hsPreparedShotAllowed) hsDrain()
            return
        }

        // If we're powered off, instantly stop firing.
        if (!isPowered) {
            stopFiring()
            return
        }

        // The fire frame set WeaponAnimation::bFireShot last frame; ShipManager drains the factory (GetProjectile until
        // it returns nothing: one shot, a burst's pieces or a simultaneousFire volley) on the frame after it, as
        // in Hyperspace (the first shot leaves one frame after the fire frame, in every weapon family).
        if (hsFireShot && hsPreparedShotAllowed) hsDrain()

        // Hyperspace ProjectileFactory::Update: the volley is built, the launcher's WeaponAnimation::Update runs (not
        // firing yet) and only then StartFire, so the fire animation first advances on the next frame.
        if (hsStartPending) hsStartPending = false
        else firingAnimationTimer += dt

        // Surprisingly, weapons charge while firing.

        // Calculate the current frame, without taking into account multiple charges.
        // Otherwise all but the first shot would fire instantly.
        val singleChargeFrame = animation.fireIndex(firingAnimationTimer, totalAnimationTime)

        if (waitingToFireAt != null && singleChargeFrame >= animation.fireFrame) {
            if (shotsFired == 0) browserRecordVolley(waitingToFireAt!!.ship)
            if (hsQueueMode) {
                hsFireShot = true
                waitingToFireAt = null
                if (hsSimultaneousFire) targets.clear()
            } else {
            fireFrameHit()
            waitingToFireAt = null
            }
            if (!hsQueueMode && hsSimultaneousFire && targets.isNotEmpty()) {
                while (targets.isNotEmpty()) {
                    waitingToFireAt = targets.removeAt(targets.lastIndex)
                    fireFrameHit()
                    waitingToFireAt = null
                }
                damageCloak()
            }
        }

        if (firingAnimationTimer >= shotFireTime) {
            if (targets.isEmpty()) {
                if (hsFireShot && hsPreparedShotAllowed) hsDrain()
                if (hsFireShot && hsQueue.isNotEmpty()) {
                    // the animation ends; the queued volley waits for the weapon system (still powered, not deleted)
                    val held = ArrayList(hsQueue)
                    stopFiring()
                    hsQueue += held
                    hsFireShot = true
                } else stopFiring()
            } else {
                shotsFired++
                // WeaponAnimation::Update (0x4609e0) runs one continuous tracker over the charge segments: the next
                // segment starts where this one overshot (as in Hyperspace).
                val overshoot = firingAnimationTimer - shotFireTime
                primeShot()
                firingAnimationTimer = overshoot
            }
        }
    }

    override fun render(g: Graphics) {
        if (isFiring) {
            val frame = animation.spriteAt(ship.sys, fireAnimationFrame)
            frame.draw(0f, 0f, launcherAlpha)

            // Keep rendering the chain lights even when firing
            renderChainChargeLights()
        } else {
            super.render(g)
        }
    }

    /**
     * The ship-space position a shot of the given charge leaves from, as set by
     * the hardpoint the weapon is in right now.
     */
    fun spawnPosition(charge: Int): IPoint {
        updateSpawnFromHardpoint()
        return projectileSpawnPos!! + projectileSpawnChargeOffset * charge
    }

    private fun updateSpawnFromHardpoint() {
        // Artillery keeps the position it was fired from.
        if (artilleryOrigin != null)
            return

        val weapons = ship.weapons ?: return
        if (ship.hardpoints.none { it.weapon === this })
            return

        val firePos = animation.firePoint
        val spawnPos = weapons.getProjectileSpawnPos(this, firePos)
        projectileSpawnPos = spawnPos

        // Find the change in position for each subsequent shot in a charge weapon.
        val offsetFirePos = firePos + ConstPoint(-animation.chargeOffset, 0)
        val offsetSpawn = weapons.getProjectileSpawnPos(this, offsetFirePos)
        projectileSpawnChargeOffset = offsetSpawn - spawnPos
    }

    protected open fun fireFrameHit() {
        val aimedRoom = waitingToFireAt!!
        val projectile = if (xyz.znix.xftl.hs.HS.active) {
            val initial = spawnPosition(chargeIndex) + ship.weaponFireDirection * launchAdvance
            val context = xyz.znix.xftl.hs.weapons.HsProjectileConstruction.Context(
                xyz.znix.xftl.math.ConstFPoint(initial.x.toFloat(), initial.y.toFloat()), aimedRoom.pixelCentre,
                ship, xyz.znix.xftl.hs.weapons.HsWeapons.shipId(ship))
            xyz.znix.xftl.hs.weapons.HsProjectileConstruction.with(context) { buildProjectile(aimedRoom) }
        } else buildProjectile(aimedRoom)
        projectile.entryAngle = entryAngle
        launchProjectile(projectile)

        // For the chain ion, mark the projectile as doing more damage
        if (type.boost?.type == AbstractWeaponBlueprint.BoostType.DAMAGE) {
            projectile.chainDamage = (type.boost!!.perShot * firingChainCount).toInt()
        }

        type.launchSounds?.get()?.play()
    }

    /**
     * How far past the fire point a projectile starts, along the direction
     * the ship fires in. ProjectileFactory::Update (0x40dc80) moves missiles
     * (blueprint type MISSILES) 16 pixels that way, and nothing else.
     */
    protected open val launchAdvance: Int get() = 0

    protected fun launchProjectile(projectile: AbstractProjectile) {
        // Charge weapons shift a bit on each launch.
        val spawnPos = spawnPosition(chargeIndex) + ship.weaponFireDirection * launchAdvance

        // Depending on whether we're the player or enemy ship, we need
        // to fly in different directions as they're angled differently.
        val endPos = spawnPos + ship.weaponFireDirection * 5000

        projectile.setInitialPath(spawnPos, endPos)
        // Native keeps the actual destination target separately from the outgoing heading.
        if (xyz.znix.xftl.hs.HS.active && projectile is AbstractWeaponProjectile)
            projectile.targetPos = projectile.calculateTargetPosition()

        ship.projectiles += projectile

        // Hyperspace ProjectileFactory::GetProjectile (priority -1000): PROJECTILE_FIRE.
        if (xyz.znix.xftl.hs.HS.luaActive) xyz.znix.xftl.hs.weapons.HsWeaponsLua.projectileFire(projectile, this)
    }

    /**
     * ProjectileFactory::Update (HS rewrite, CustomWeapons.cpp): the volley is constructed when the weapon fires, one
     * projectile per target in target order, the idx-th at the fire location moved by iChargeOffset * idx (missiles
     * 16 px further along the firing direction); entryAngle, then the chain damage boost ((boostLevel - 1) * amount).
     */
    protected open fun hsConstructVolley(aims: List<Room>) {
        hsQueue.clear()
        for ((idx, room) in aims.withIndex()) hsQueue += hsConstruct(room, idx) { buildProjectile(room) }
    }

    protected fun <P : AbstractWeaponProjectile> hsConstruct(room: Room, idx: Int, build: () -> P): P {
        val initial = spawnPosition(idx) + ship.weaponFireDirection * launchAdvance
        val context = xyz.znix.xftl.hs.weapons.HsProjectileConstruction.Context(
            xyz.znix.xftl.math.ConstFPoint(initial.x.toFloat(), initial.y.toFloat()), room.pixelCentre,
            ship, xyz.znix.xftl.hs.weapons.HsWeapons.shipId(ship))
        val projectile = xyz.znix.xftl.hs.weapons.HsProjectileConstruction.with(context, build)
        projectile.entryAngle = entryAngle
        projectile.setInitialPath(initial, initial + ship.weaponFireDirection * 5000)
        projectile.targetPos = projectile.calculateTargetPosition()
        if (type.boost?.type == AbstractWeaponBlueprint.BoostType.DAMAGE)
            projectile.chainDamage = (type.boost!!.perShot * firingChainCount).toInt()
        return projectile
    }

    /**
     * WeaponSystem::GetPreparedProjectile (1.6.14 0x636a10, 1.6.9 0x610980) asks the factories for a shot only while the
     * weapon system is Functioning (vtable +0x2c, 0x63a960 / 0x6153d0: powered, which a system holding only weapons of
     * power 0 is not). In Hyperspace a weapon without `<power>` charges and fires with the system at 0 bars,
     * but its shot leaves only once the system gets a bar; an enemy's never leaves.
     */
    private val hsPreparedShotAllowed: Boolean
        get() {
            val weapons = ship.weapons ?: return true
            if (ship.hardpoints.none { it.weapon === this }) return true
            return weapons.powerSupplied > 0
        }

    /** ShipManager's loop over the factory: every projectile GetProjectile hands out enters its owner's space. */
    private fun hsDrain() {
        while (true) {
            val projectile = hsGetProjectile() ?: break
            if (projectile !in ship.projectiles) ship.projectiles += projectile
        }
    }

    /**
     * ProjectileFactory::GetProjectile. Native 0x40d120: with FireShot() (the fire frame) a non-empty queue plays a
     * launch sound (not for a bomb, nor for a burst with fewer left than its pieces), FiredWeapon on the cloak when the
     * queue holds NumTargetsRequired, pops the back and sets bFiredOnce; without FireShot only a burst with fewer
     * left than its pieces pops. Hyperspace (CustomWeapons.cpp): a burst keeps popping until a whole number of
     * groups is left and the group takes the position of its first piece (the charge flak offset fix);
     * simultaneousFire keeps popping until the queue is empty; then PROJECTILE_FIRE(projectile, weapon)
     * (priority -1000, outermost).
     */
    override fun hsGetProjectile(): AbstractProjectile? {
        val fireShot = hsFireShot
        hsFireShot = false
        val queue = hsQueue
        val minis = hsMiniCount
        val burst = minis > 0
        var ret: AbstractProjectile? = null
        if (queue.isNotEmpty()) {
            val n = queue.size
            val partial = burst && n < minis
            if (fireShot || partial) {
                if (fireShot && !partial) type.launchSounds?.get()?.play()
                val required = if (maxTotalCharges > 1) maxOf(1, totalReadyCharges) else hsNumShots
                if (required == n) damageCloak()
                ret = queue.removeAt(queue.lastIndex)
                hsFiredOnce = true
            }
        }
        if (queue.isNotEmpty()) {
            if (fireShot && hsSimultaneousFire) HsProjectileQueue.simultaneousFireWeapon = this
            val simultaneous = HsProjectileQueue.simultaneousFireWeapon === this
            if (burst) {
                if (!fireShot && ret == null) {
                    if (queue.size % minis != 0) return hsFired(queue.removeAt(queue.lastIndex))
                    else if (simultaneous) ret = queue.removeAt(queue.lastIndex)
                }
                if (ret != null) {
                    val i = (queue.size / minis) * minis
                    if (i < queue.size) {
                        for (j in i + 1 until queue.size) hsPlaceAt(queue[j], queue[i])
                        hsPlaceAt(ret, queue[i])
                    }
                }
            } else if (simultaneous && !fireShot && ret == null) ret = queue.removeAt(queue.lastIndex)
        } else if (HsProjectileQueue.simultaneousFireWeapon === this) HsProjectileQueue.simultaneousFireWeapon = null
        return hsFired(ret)
    }

    private fun hsFired(projectile: AbstractProjectile?): AbstractProjectile? {
        if (projectile != null && xyz.znix.xftl.hs.HS.luaActive)
            xyz.znix.xftl.hs.weapons.HsWeaponsLua.projectileFire(projectile, this)
        return projectile
    }

    /**
     * position and last_position copied from another queued projectile; the heading and the target stay
     * (CustomWeapons.cpp GetProjectile copies only those two). [AbstractProjectile.targetPos] is a live view of the
     * projectile's mutable point, which setInitialPath overwrites, so the target is copied out first.
     */
    private fun hsPlaceAt(projectile: AbstractProjectile, from: AbstractProjectile) {
        val target = projectile.targetPos.let {
            if (it is xyz.znix.xftl.math.FPoint) xyz.znix.xftl.math.ConstFPoint(it.xf, it.yf) else xyz.znix.xftl.math.ConstFPoint(it.x.toFloat(), it.y.toFloat())
        }
        val at = from.position
        val far = xyz.znix.xftl.math.ConstFPoint(at.xf + ship.weaponFireDirection.x * 5000f, at.yf + ship.weaponFireDirection.y * 5000f)
        projectile.setInitialPath(at, far)
        projectile.targetPos = target
        val last = from.hsExt?.lastPosition
        if (last != null) projectile.hsExt?.lastPosition?.set(last)
    }

    override fun fire(targetSource: () -> Room) {
        check(!isFiring) { "Cannot file while already firing!" }

        // This weapon is firing from its own hardpoint.
        artilleryOrigin = null

        for (i in 0 until totalReadyCharges * hsNumShots) {
            targets.add(targetSource())
        }

        // Store the current chain count, in case we need it for the ion charger.
        // (we need the pre-firing value, as it determines the projectile damage)
        firingChainCount = chainCount

        // The volley's projectiles take ProjectileFactory::currentEntryAngle, drawn when the weapon was aimed (aimDraw).
        entryAngle = volleyEntryAngle()
        if (hsSimultaneousFire && maxTotalCharges > 1) hsAnimChargeOffset = totalReadyCharges - 1
        hsVolleyCharges = totalReadyCharges
        // ProjectileFactory::NumTargetsRequired (0x40d5f0): a target a charge level, else a target a shot
        val required = if (maxTotalCharges > 1) maxOf(1, totalReadyCharges) else maxOf(1, hsNumShots)
        fire()
        browserVolleyLeaves(required)
        if (hsQueueMode) { hsConstructVolley(targets); hsStartPending = true; hsSpendMissiles() }
        primeShot()
    }

    /** ProjectileFactory::QueuedShots: a shot of the volley not out yet (Hyperspace: its queued projectiles). */
    override val browserQueuedShots: Boolean get() = hsQueuedShots > 0

    override fun fireFromDrone(drone: CombatDrone, target: Room) {
        // If this is a multi-shot weapon, only fire a single shot.
        // We don't have any way of doing more than that.

        // SpaceDrone::GetNextProjectile (0x429ee0) builds the shot at Point((int)x, (int)y) of the drone: whole pixels,
        // cut toward zero (as in native 1.6.14), as the defence drone's laser.
        val position = drone.flightController.position
        val start = xyz.znix.xftl.math.ConstFPoint(position.xf.toInt().toFloat(), position.yf.toInt().toFloat())
        val projectile = if (xyz.znix.xftl.hs.HS.active) {
            val context = xyz.znix.xftl.hs.weapons.HsProjectileConstruction.Context(
                start, target.pixelCentre, target.ship,
                xyz.znix.xftl.hs.weapons.HsWeapons.shipId(drone.ownerShip))
            xyz.znix.xftl.hs.weapons.HsProjectileConstruction.with(context) { buildProjectile(target) }
        } else buildProjectile(target)
        // GetNextProjectile picks and plays the launch sound once the shot is built and initialised (its hit, shield
        // and miss picks first), before it returns the shot: Hyperspace's DRONE_FIRE (priority -100) comes after.
        type.launchSounds?.get()?.play()
        // Hyperspace SpaceDrone::GetNextProjectile (priority -100): DRONE_FIRE may stop the shot.
        if (xyz.znix.xftl.hs.HS.luaActive && xyz.znix.xftl.hs.weapons.HsWeaponsLua.droneFire(projectile, drone)) return
        target.ship.projectiles += projectile

        // Draw the projectile on top of the ship. By default it's
        // set to draw under the ship, as it expects to be launched
        // from one ship area to another, at which point it switches this.
        projectile.drawUnderShip = false

        // Prevent defence drones from firing on this shot.
        projectile.firedByDrone = true

        projectile.setInitialPath(start, projectile.calculateTargetPosition())
        if (xyz.znix.xftl.hs.HS.active) projectile.hsCurrentSpace = target.ship
    }

    /**
     * Artillery.loadSystem: the mount the artillery fires from, which the save does not hold. The original asks the mount
     * for the fire location on every shot (ProjectileFactory::Update 0x40dc80, WeaponAnimation::GetFireLocation), so a
     * burst saved between two shots goes on from it after Continue; without it the next shot would have no spawn position.
     */
    fun restoreArtilleryOrigin(origin: IPoint) {
        artilleryOrigin = origin
        projectileSpawnPos = origin
        projectileSpawnChargeOffset = ConstPoint.ZERO
    }

    /**
     * ArtillerySystem::OnLoop's ProjectileFactory::Fire: a volley at [possibleTargets] from the artillery's mount
     * [origin]. [aimed]: Hyperspace's targetable artillery, fired at the player's aim.
     */
    open fun fireFromArtillery(possibleTargets: List<Room>, origin: IPoint, aimed: Boolean = false) {
        val shots = if (aimed) possibleTargets else artilleryAimPoints(possibleTargets, hsNumShots)
        // ArtillerySystem::OnLoop calls ProjectileFactory::Fire with its points; the player's aim drew at the click.
        if (!aimed) aimDraw()
        fireArtilleryVolley(origin, shots, shots)
    }

    /** ArtillerySystem::OnLoop's points picked again on a frame of a volley still leaving (Artillery.aimAgain). */
    internal fun artilleryPoints(possibleTargets: List<Room>): List<Room> = artilleryAimPoints(possibleTargets, hsNumShots)

    /** ProjectileFactory::currentEntryAngle in radians, for the projectiles of the volley starting now. */
    private fun volleyEntryAngle(): Float = Math.toRadians(currentEntryAngle.toDouble()).toFloat()

    /**
     * ArtillerySystem::OnLoop (1.6.14 0x634f20, 1.6.9 0x60ef90) for a laser, missile or bomb: GetRandomTargettingPoint
     * (false) (random32() % rooms) until [count] distinct points are held, a repeat taking the earlier one's place at
     * the end (flak overrides this: a point per piece, repeats kept). Past the room count the original never ends;
     * here each room is aimed at once then.
     */
    protected fun artilleryAimPoints(possibleTargets: List<Room>, count: Int): List<Room> =
        xyz.znix.xftl.ai.ShipAI.aimPoints(count, possibleTargets.size, false) { ftl.browser.BrowserRandom.pick(possibleTargets) }

    /**
     * The artillery's factory fires like a weapon's (ProjectileFactory::Update, 1.6.14 0x40dc80): the launcher plays
     * its fire animation and the shots leave at its fire frame from [origin], one fire cycle per room of [shots];
     * with Hyperspace the volley is built at once from [volley] (the queued projectiles).
     */
    protected fun fireArtilleryVolley(origin: IPoint, shots: List<Room>, volley: List<Room>) {
        artilleryOrigin = origin
        projectileSpawnPos = origin
        projectileSpawnChargeOffset = ConstPoint.ZERO

        targets += shots

        // drawn by the caller's ProjectileFactory::Fire (aimDraw), after its target picks
        entryAngle = volleyEntryAngle()

        // This applies boost for artillery weapons
        // Eg multiverse's playable flagship.
        fire()
        if (hsQueueMode) { hsConstructVolley(volley); hsSpendMissiles() }

        primeShot()
    }

    override fun onJump() {
        super.onJump()

        // Whatever we were firing at was left behind at the previous beacon.
        stopFiring()
        waitingToFireAt = null
    }

    protected fun stopFiring() {
        isFiring = false
        targets.clear()
        // A depowered/cancelled burst cannot retain a primed shot at a ship
        // which may later be destroyed. Do not revive it after power/restore.
        waitingToFireAt = null

        // Save space in the savefile, as these aren't written if they're zero.
        entryAngle = 0f
        firingAnimationTimer = 0f
        shotsFired = 0
        firingChainCount = 0
        hsAnimChargeOffset = 0
        hsVolleyCharges = 0
        // ProjectileFactory::Update unpowered: the queued projectiles are deleted (a jump leaves them behind too).
        hsQueue.clear()
        hsFireShot = false
        hsStartPending = false
        if (HsProjectileQueue.simultaneousFireWeapon === this) HsProjectileQueue.simultaneousFireWeapon = null
    }

    override fun saveToXML(elem: Element, refs: ObjectRefs) {
        super.saveToXML(elem, refs)

        // The rest of a volley aimed at a ship that was destroyed or jumped away mid-burst has nothing to hit
        // and the save holds no such ship: save the weapon as done firing.
        val aimedAt = listOfNotNull(waitingToFireAt) + targets
        if (aimedAt.any { !refs.isRegistered(it.ship) } || hsQueue.any { !refs.isRegistered(it.targetShip) })
            return

        if (waitingToFireAt != null) {
            val fireAtElem = Element("waitingToFireAt")
            SaveUtil.addAttr(fireAtElem, "ship", refs[waitingToFireAt!!.ship])
            SaveUtil.addAttrInt(fireAtElem, "roomId", waitingToFireAt!!.id)
            elem.addContent(fireAtElem)
        }

        SaveUtil.addTagFloat(elem, "entryAngle", entryAngle, 0f)
        SaveUtil.addTagBoolIfTrue(elem, "isFiring", isFiring)
        SaveUtil.addTagFloat(elem, "fireAnimationTimer", firingAnimationTimer, 0f)
        SaveUtil.addTagInt(elem, "shotsFired", shotsFired, 0)
        SaveUtil.addTagInt(elem, "firingChainCount", firingChainCount, 0)
        SaveUtil.addTagInt(elem, "hsAnimChargeOffset", hsAnimChargeOffset, 0)

        for (target in targets) {
            val targetElem = Element("target")
            SaveUtil.addAttr(targetElem, "ship", refs[target.ship])
            SaveUtil.addAttrInt(targetElem, "roomId", target.id)
            elem.addContent(targetElem)
        }

        // The constructed volley (queuedProjectiles), front to back.
        for (projectile in hsQueue) {
            val queuedElem = Element("hsQueued")
            SaveUtil.addAttr(queuedElem, "loadType", projectile.serialisationType)
            projectile.saveToXML(queuedElem, refs)
            elem.addContent(queuedElem)
        }
        SaveUtil.addTagBoolIfTrue(elem, "hsFiredOnce", hsFiredOnce)
    }

    override fun loadFromXML(elem: Element, refs: RefLoader) {
        super.loadFromXML(elem, refs)

        entryAngle = SaveUtil.getOptionalTagFloat(elem, "entryAngle") ?: 0f
        firingAnimationTimer = SaveUtil.getOptionalTagFloat(elem, "fireAnimationTimer") ?: 0f
        isFiring = SaveUtil.getOptionalTagBool(elem, "isFiring") ?: false
        shotsFired = SaveUtil.getOptionalTagInt(elem, "shotsFired") ?: 0
        firingChainCount = SaveUtil.getOptionalTagInt(elem, "firingChainCount") ?: 0
        hsAnimChargeOffset = SaveUtil.getOptionalTagInt(elem, "hsAnimChargeOffset") ?: 0

        val waitingToFireAtElem = elem.getChild("waitingToFireAt")
        if (waitingToFireAtElem != null) {
            val roomId = SaveUtil.getAttrInt(waitingToFireAtElem, "roomId")
            val shipRef = SaveUtil.getAttr(waitingToFireAtElem, "ship")
            refs.asyncResolve(Ship::class.java, shipRef) { waitingToFireAt = it!!.rooms[roomId] }
        }

        for (targetElem in elem.getChildren("target")) {
            val roomId = SaveUtil.getAttrInt(targetElem, "roomId")
            val shipRef = SaveUtil.getAttr(targetElem, "ship")
            refs.asyncResolve(Ship::class.java, shipRef) { targets += it!!.rooms[roomId] }
        }

        hsFiredOnce = SaveUtil.getOptionalTagBool(elem, "hsFiredOnce") ?: false
        hsQueue.clear()
        val queued = elem.getChildren("hsQueued")
        val slots = arrayOfNulls<AbstractProjectile>(queued.size)
        for ((i, queuedElem) in queued.withIndex()) {
            IProjectile.loadFromXML(ship.sys, queuedElem, refs, SaveUtil.getAttr(queuedElem, "loadType")) {
                slots[i] = it as AbstractProjectile
                hsQueue.clear(); slots.filterNotNullTo(hsQueue)
            }
        }
    }

    private fun primeShot() {
        isFiring = true
        waitingToFireAt = targets.removeAt(targets.lastIndex)
        firingAnimationTimer = 0f

        // Damage the cloak when the last shot is fired (Hyperspace: GetProjectile decides, see hsGetProjectile)
        if (targets.isEmpty() && !hsQueueMode) {
            damageCloak()
        }
    }

    protected abstract fun buildProjectile(target: Room): AbstractWeaponProjectile
}
