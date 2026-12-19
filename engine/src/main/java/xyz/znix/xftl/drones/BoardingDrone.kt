package xyz.znix.xftl.drones

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.crew.AbstractCrew
import xyz.znix.xftl.f
import xyz.znix.xftl.layout.Room
import xyz.znix.xftl.math.ConstPoint
import xyz.znix.xftl.math.IPoint
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint
import xyz.znix.xftl.weapons.FlyingDroneProjectile
import xyz.znix.xftl.weapons.IProjectile
import xyz.znix.xftl.weapons.ProjectileContact

class BoardingDrone(type: DroneBlueprint) : AbstractIndoorsDrone(type) {
    override val occupancySlotType get() = AbstractCrew.SlotType.INTRUDER

    // The ion intruder is the BOARDER_ION blueprint: IonDrone (vtable 0x90d060)
    // with IonDroneAnimation (0x90c504) instead of BoarderDrone.
    private val isIonIntruder: Boolean get() = type.name == "BOARDER_ION"

    /** The landed ion intruder's pulse clock (diagnostics). */
    val ionClock: IonPulseClock? get() = (pawn as? BoardingPawn)?.ionClock

    /** The landed ion intruder's IonDrone::lastRoom (checks). */
    internal var ionLastRoom: Room?
        get() = (pawn as? BoardingPawn)?.lastRoom
        set(value) { (pawn as? BoardingPawn)?.lastRoom = value }
    override val pawnCodename: String get() = if (isIonIntruder) "boarder_ion" else "battle"

    private var projectile: FlyingDrone? = null
    /** The pod in flight's speed in px/s (checks), null once it has landed or before it launched. */
    internal val podSpeed: Int? get() = projectile?.speed
    // HS GPL-3.0-or-later 1b05a07 CustomDamage.cpp BoarderPodDrone::CollisionMoving delivery guard.
    private var hsLastPod: FlyingDrone? = null
    var hsPodDelivered = false
    var hsPodDeployed = false
    /** The native pod remains a valid Lua object after delivery, although it no longer accepts collisions. */
    val hsCollisionBody: xyz.znix.xftl.hs.weapons.HsDroneCollisionBody? get() = hsLastPod

    override fun init(ownerShip: Ship) {
        super.init(ownerShip)

        // If we're being deserialised, don't launch another drone.
        if (projectile == null && pawn == null) {
            launchDroneProjectile()
        }
    }

    private fun launchDroneProjectile() {
        val enemyShip = ownerShip.sys.getEnemyOf(ownerShip)!!
        // The pod's real target is only picked when it enters the target's space
        // (BoarderPodDrone::PickDestination 0x420b70, see FlyingDrone.calculateTargetPosition),
        // so this room only gives the projectile its ship.
        projectile = FlyingDrone(enemyShip.rooms.first())
        if (xyz.znix.xftl.hs.HS.active) { hsLastPod = projectile; hsPodDeployed = true; hsPodDelivered = false }

        // Start in the centre of the drones room, per vanilla
        // A pod made by CreateSpaceDrone on a ship without a drone system launches from the ship's first room.
        val startingPoint = (ownerShip.drones?.room ?: ownerShip.rooms.first()).pixelCentre

        // The direction the drone flies in depends on whether this is
        // a player ship or an enemy ship, as it's supposed to go
        // forwards out of both of them.
        val endPoint = startingPoint + ownerShip.weaponFireDirection * 5000

        projectile!!.setInitialPath(startingPoint, endPoint)

        ownerShip.projectiles += projectile!!
    }

    // HS 1b05a07 CustomDrones.cpp CrewAI::UpdateDrones suppresses orders, while Balance.cpp's
    // CrewDrone::OnLoop / IonDroneAnimation::UpdateShooting still run for controllable ion drones.
    override fun updatePawnPassive(dt: Float) {
        if (!isIonIntruder) return
        val pawn = this.pawn as BoardingPawn
        pawn.tickIon(dt)
        if (pawn.standingShipHostile && pawn.pathingTarget == null) {
            // ShipManager::UpdateCrewMembers (1.6.14 0x4aa670) takes the pulse right after the drone's own loop;
            // Hyperspace's hook after the whole crew loop (HsCrewRoomDamage.pass, hsTakeRoomDamage)
            if (xyz.znix.xftl.hs.HS.active) pawn.ionPulseDue = true else pawn.fireIonIfReady()
        }
    }

    // The body's rooms are picked by the crew AI of the ship it boarded, as every boarder's: CrewAI::OnLoop (1.6.14
    // 0x629d80) lists it among the intruders and its intruder pass (0x628690, room pick 0x628490) moves it (see
    // IntruderCrewAI). Neither BoarderDrone nor IonDrone picks a room itself.
    override fun updatePawn(dt: Float) {}

    override fun update(dt: Float) {
        super.update(dt)

        // Check if the player ship jumped away or shot down the projectile
        if (pawn != null || hsCrewLost)
            return

        val projectile = this.projectile
        if (projectile == null) {
            // No projectile and no pawn? This probably shouldn't happen.
            destroy()
            return
        }

        // Check if the enemy ship changed, for example if it was killed.
        if (dropPodAtFormerTarget(projectile)) return
        val enemyShip = ownerShip.sys.getEnemyOf(ownerShip)!!

        if (!ownerShip.projectiles.contains(projectile) && !enemyShip.projectiles.contains(projectile)) {
            // The projectile has vanished, for example if it was
            // greeted by a defence drone.
            destroy()
        }
    }

    override fun onEnemyShipUpdated() {
        val p = pawn
        if (p != null && ship != ownerShip && fightEndedAt(ship)) {
            fightEnded(p.health > 0f)
            return
        }
        // A pod still in flight at a ship that is no longer here (destroyed or gone): CombatControl::Clear's
        // ShipManager::SetTarget(0) (1.6.14 0x4a2b30) takes every space drone's target at the change itself, and
        // DroneSystem::OnLoop (0x639a50) takes the pod out on its next loop. Ours goes now: a save in between (the
        // destroyed or escaped ship's event box autosaves first) holds no such ship (WorldManager::SaveGame 0x61a3a0)
        // to aim the pod at. A target still here (its crew died, it surrendered) keeps the next update's way.
        val pod = projectile
        if (p == null && !hsCrewLost && pod != null && pod.targetShip?.let { ownerShip.sys.isShipPresent(it) } == false) {
            dropPodAtFormerTarget(pod)
            return
        }
        super.onEnemyShipUpdated()
    }

    /**
     * The pod's target is no longer this ship's enemy (it was destroyed, left, or its fight ended): the pod is taken
     * out of play, as [fightEnded] when that ship is still here and the fight with it is over, else destroyed.
     */
    private fun dropPodAtFormerTarget(pod: FlyingDrone): Boolean {
        val enemyShip = ownerShip.sys.getEnemyOf(ownerShip)
        if (enemyShip != null && enemyShip == pod.targetShip) return false
        val target = pod.targetShip
        if (target != null && fightEndedAt(target)) fightEnded(true) else destroy()
        return true
    }

    /**
     * The player's fight with [target] is over while that ship is still here (its crew died, it surrendered or it
     * was destroyed): ShipManager::SetTarget(0) (1.6.14 0x4a2b30) gives every space drone a null movement target,
     * so the pod's CanBeDeployed (1.6.9 0x41e860) is false and DroneSystem::OnLoop (0x639a50) takes the player's
     * drone out of play, see [fightEnded]. A drone without a drone system (CreateSpaceDrone) is not in that loop.
     */
    private fun fightEndedAt(target: Ship): Boolean =
        ownerShip.isPlayerShip && ownerShip.sys.isShipPresent(target) && ownerShip.sys.getEnemyOf(ownerShip) !== target &&
            ownerShip.drones?.drones?.any { it?.instance === this } == true

    /**
     * DroneSystem::OnLoop (0x639a50) for a drone that cannot be deployed, on the player's ship: SetDeployed(false)
     * (BoarderPodDrone::SetDeployed 0x4227b0 takes its crew drone off the other ship) and DePowerDrone, with no
     * destroyed state, so no rebuild time. Hyperspace's hook (CustomDrones.cpp DroneSystem::OnLoop) runs first: with
     * BOARDER_RECOVERY (Multiverse ships carry it in FOR_MULTIVERSE) a pod that is not dead, and whose delivered
     * drone is alive, gives its drone part back.
     */
    private fun fightEnded(alive: Boolean) {
        if (xyz.znix.xftl.hs.HS.active && alive && ownerShip.hasAugment("BOARDER_RECOVERY"))
            ownerShip.dronesCount++
        removeInstance()
    }

    override fun removeInstance(keepDeployed: Boolean) {
        super.removeInstance(keepDeployed)

        // If a flying drone was sent out, get rid of it.
        projectile?.destroyFlying()
    }

    // The lights are the pawn's layer1 frame (AbstractIndoorsDrone.Pawn.drawImage).
    override fun drawPawn() {}

    override fun makePawn(room: Room): Pawn = BoardingPawn(room)

    override fun saveToXML(elem: Element, refs: ObjectRefs) {
        super.saveToXML(elem, refs)

        if (projectile != null) {
            val projectileElem = Element("projectile")
            SaveUtil.addRoomRef(elem, "targetRoom", refs, projectile!!.target)
            projectile!!.saveToXML(projectileElem, refs)
            if (xyz.znix.xftl.hs.HS.active) {
                SaveUtil.addAttrBool(projectileElem, "hsPodDeployed", hsPodDeployed)
                SaveUtil.addAttrBool(projectileElem, "hsPodDelivered", hsPodDelivered)
            }
            elem.addContent(projectileElem)
        }
    }

    override fun loadFromXML(elem: Element, refs: RefLoader, containingShip: Ship) {
        // Load the flying projectile first, before onInit is called.
        val projectileElem = elem.getChild("projectile")
        if (projectileElem != null) {
            SaveUtil.getRoomRef(elem, "targetRoom", refs) { target ->
                projectile = FlyingDrone(target)
                if (xyz.znix.xftl.hs.HS.active) {
                    hsLastPod = projectile
                    hsPodDeployed = projectileElem.getAttributeValue("hsPodDeployed")?.toBoolean() ?: true
                    hsPodDelivered = projectileElem.getAttributeValue("hsPodDelivered")?.toBoolean() ?: false
                }
                projectile!!.loadPropertiesFromXML(projectileElem, refs)
                containingShip.projectiles.add(projectile!!)
            }
        }

        super.loadFromXML(elem, refs, containingShip)
    }

    /**
     * The projectile that represents the drone flying through space towards
     * the target ship.
     */
    inner class FlyingDrone(target: Room) : FlyingDroneProjectile(target.ship), xyz.znix.xftl.hs.weapons.HsDroneCollisionBody {
        var target: Room = target
            private set

        // We have to use our target ship for initialisation, as we're deserialised
        // before ownerShip is set.
        private val game = target.ship.sys

        // The portrait frame of the robot, which is shown on top
        // of the thruster sprite
        // Hyperspace BoarderPodDrone constructor (CustomDrones.cpp): a custom drone's pod is its race's `_fly` image.
        val hsRace = if (xyz.znix.xftl.hs.HS.active) xyz.znix.xftl.hs.weapons.HsDrones.customRace(type.name) else null
        private val portraitSpec = (if (hsRace != null) game.animations.getOrNull("${hsRace}_fly") else null)
            ?: game.animations.crewStrip("${pawnCodename}_portrait")
        val portrait = portraitSpec.spriteAt(game, 0)

        // The pod's lights: the same frame of the sheet's `_layer1` image in the owner's drone light colour, as the
        // crew drone's (BoarderPodDrone's colorSheet; in Hyperspace the enemy's pod in flight has red lights).
        private val lights = portraitSpec.sheet.sheetPath.takeIf { it.endsWith("_base.png") }
            ?.let { game.getImgIfExists(it.removeSuffix("_base.png") + "_layer1.png") }
            ?.let { portraitSpec.sheet.getSprite(it, portraitSpec.x, portraitSpec.y) }

        val thruster = game.getImg("img/ship/drones/boarder_engine.png")

        // Boarder pods are SpaceDrones in the original: they dodge, can be
        // ion-stunned and explode like any other drone (0x4213d0, 0x421680).
        private val health = PodHealth(game, type.dodge ?: 0, explosionSpec ?: game.animations["explosion_random"])

        override val hsDroneCollisionBody: xyz.znix.xftl.hs.weapons.HsDroneCollisionBody?
            get() = if (xyz.znix.xftl.hs.HS.active) this else null
        override val collisionReceiver: Any get() = this@BoardingDrone
        override val collisionOwner: Ship get() = ownerShip
        override val collisionSpaceId: Int get() = hsCurrentSpaceId
        override val collisionSelfId: Int get() = hsSelfId
        override val collisionPosition: xyz.znix.xftl.math.FPoint get() = position
        override val collisionDodge: Int get() = type.dodge ?: 0
        override val collisionPowered: Boolean get() = isPowered
        override val collisionEnabled: Boolean get() = hsPodDeployed && !hsPodDelivered && projectile === this && pawn == null && !dead && !health.isBlowingUp
        override val collisionExploding: Boolean get() = health.isBlowingUp
        override var collisionIonStun: Float
            get() = health.ionTimer
            set(value) { health.ionTimer = value }
        override fun collisionBlowUp() = health.blowUp()

        /** The pod's hack stun: SpaceDrone::GetStunned (0x756a10) reads the BoarderPodDrone's own iHackLevel. */
        private val isPodHacked: Boolean get() = initialised && (body?.iHackLevel ?: 0) > 1

        private val isPodStunned: Boolean
            get() = health.ionTimer > 0f || isPodHacked

        // Fished out with x32dbg as I couldn't be bothered to find
        // it via static analysis, and it's not guaranteed to be correct
        // if I got some addresses swapped.
        // Note it has a 16x multiplier, to convert it from pixels per
        // SpeedFactor to pixels per second. See upstream xftl's doc/reveng-general.md.
        override val speed: Int
            get() = when {
                xyz.znix.xftl.hs.HS.active && (!hsPodDeployed || hsPodDelivered) -> 0
                // Pause when the drone is powered off
                !isPowered -> 0

                // A stunned or exploding pod doesn't move
                isPodStunned || health.isBlowingUp -> 0

                // Pause when the target is cloaked
                target.ship.isCloakActive -> 0

                // The blueprint's <speed>, 16 px per second each, as every space drone (in Hyperspace the pods
                // of BOARDER 18, A55_BOARDER 20 and GANA_BOARDER 50 fly 4.8, 5.3 and 13.3 px a 1/60 s frame,
                // SPAWN_BOARDER 999 lands within 10 frames). Every vanilla pod has 18.
                else -> (type.speed ?: VANILLA_POD_SPEED) * 16
            }

        override var drawUnderShip: Boolean = true

        override val isMissileForDD: Boolean get() = true

        // Can't collide with drones
        override val antiDroneBP: AbstractWeaponBlueprint? get() = null
        override val antiDroneExemption: Ship? get() = null

        override val drone: AbstractDrone get() = this@BoardingDrone

        // SpaceDrone::CollisionMoving only applies once the pod is out in the
        // target's space (it is hidden under its owner until then), and not
        // while it is already exploding.
        override val collisionsEnabled: Boolean get() = !drawUnderShip && !health.isBlowingUp

        // SpaceDrone's ten pixel contact distance, less a projectile's three.
        override val hitboxRadius: Int get() = 7

        override fun onProjectileContact(other: IProjectile): ProjectileContact {
            return health.contact(other, ownerShip, target.ship, position, isPowered)
        }

        override fun update(dt: Float, currentSpace: Ship) {
            if (xyz.znix.xftl.hs.HS.active && (!hsPodDeployed || hsPodDelivered)) return
            super.update(dt, currentSpace)

            // The pod is destroyed (and the drone starts its ten second
            // rebuild) once the explosion animation has finished.
            if (health.update(dt, isPodHacked, isPowered)) {
                destroy()
            }
        }

        override fun reachedTarget() {
            if (xyz.znix.xftl.hs.HS.active) hsPodDelivered = true
            // We've hit our target room.

            destroyFlying()

            // Spawn the drone pawn in the target room
            spawn(target)
            target.spawnBreach()

            // If the drone ended up in a different room due to
            // the target being full, move it back but leave it
            // pathing to somewhere else.
            if (pawn!!.room != target) {
                pawn!!.jumpTo(target, ConstPoint.ZERO)
            }
        }

        fun destroyFlying() {
            dead = true
            projectile = null

            // If there's even a single update where both the drone and projectile
            // are alive, this will cause a great deal of trouble since the drone
            // will be serialised twice - once due to being in the projectiles list,
            // and once from being in the crew list.
            // Thus we have to remove ourselves immediately, from whichever list holds us: a pod that has not yet
            // crossed into the target's space is still in its owner's (a dead pod left there until its next update
            // would be saved as a drone with neither pod nor body, and its load would launch a pod at no enemy).
            // The original pod is a SpaceDrone of its owner's drone list, saved with it only while deployed
            // (BoarderPodDrone::SaveState 1.6.14 0x420a70).
            target.ship.projectiles.remove(this)
            if (initialised) ownerShip.projectiles.remove(this)
        }

        override fun renderPreTranslated(g: Graphics) {
            if (xyz.znix.xftl.hs.HS.active && (!hsPodDeployed || hsPodDelivered)) return
            // An exploding pod is drawn as just the explosion (0x422040).
            // Undo the pod's rotation so the animation isn't turned.
            g.pushTransform()
            g.rotate(0f, 0f, -Math.toDegrees(rotation.toDouble()).toFloat())
            val exploding = health.renderExplosion()
            g.popTransform()
            if (exploding)
                return

            // Centre the drone on the supplied x,y coordinates.
            val size = portrait.imageSize
            val offset = ConstPoint(-size.x / 2, -size.y / 2)

            // 'up' in the sprite is forwards, rotate it so that is the case.
            val angleOffset = 90 // In degrees because that's what Slick uses.

            g.rotate(0f, 0f, angleOffset.f)

            portrait.draw(offset)
            lights?.draw(offset, if (ownerShip.isPlayerShip) AbstractIndoorsDrone.DRONE_LIGHT_PLAYER else AbstractIndoorsDrone.DRONE_LIGHT_ENEMY)
            thruster.draw(offset)
        }

        override fun onSwitchedToTarget() {
            super.onSwitchedToTarget()

            drawUnderShip = false
        }

        override fun calculateTargetPosition(): IPoint {
            // BoarderPodDrone::PickDestination (0x420b70) runs when the pod enters the target's
            // space: the destination is ShipManager::GetRandomTargettingPoint(true) (0x49b450),
            // the centre of the room of a uniformly random system (rand % systemCount). The
            // original would divide by zero on a ship with no systems, so any room is used then.
            val rooms = target.ship.rooms
            val withSystem = rooms.filter { it.system != null }
            target = ftl.browser.BrowserRandom.pick(withSystem.ifEmpty { rooms })
            return target.pixelCentre
        }

        // Pods are never removed by hitting a projectile (onProjectileContact
        // never reports DESTROYED), they explode and are removed by update.
        override fun hitOtherProjectile(currentSpace: Ship) {
        }

        override fun crossedShieldLine() {
            super.crossedShieldLine()

            // Hitting a super shield doesn't damage it, but does destroy the drone.
            if (target.ship.superShield > 0) {
                health.blowUp()
            }
        }

        override fun saveToXML(elem: Element, refs: ObjectRefs) {
            super.saveToXML(elem, refs)

            SaveUtil.addAttrBool(elem, "drawUnderShip", drawUnderShip)
            health.saveToXML(elem)
        }

        override fun loadPropertiesFromXML(elem: Element, refs: RefLoader) {
            super.loadPropertiesFromXML(elem, refs)

            drawUnderShip = SaveUtil.getAttrBool(elem, "drawUnderShip")
            health.loadFromXML(elem)
        }
    }

    private inner class BoardingPawn(room: Room) : AbstractIndoorsDrone.Pawn(room) {
        // Always fight by shooting a laser
        override val canPunch: Boolean get() = false
        override val canFight: Boolean
            get() {
                // Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Gameplay/DroneVTable.cpp
                // (CrewDrone::_HS_CanFight): a BOARDER_ION drone fights only through a `boarder_ion` race, never its species'.
                if (isIonIntruder && xyz.znix.xftl.hs.HS.active) {
                    if (!xyz.znix.xftl.hs.crew.CustomCrewManager.isRace("boarder_ion")) return false
                }
                return hsFlag(xyz.znix.xftl.hs.stat.CrewStat.CAN_FIGHT) ?: !isIonIntruder
            }
        // BoarderDrone::ReadyToFight (0x75a150) is CrewMember::AtFinalGoal; IonDrone's (0x76c0f0) is 0
        override val readyToFight: Boolean get() = !isIonIntruder && standingPosition != null

        // Ported from FTL-Hyperspace (GPL-3.0-or-later) 1b05a07 src/game/Ship/CrewMember_Extend.cpp (CrewDrone constructor):
        // the BOARDER_ION drone is marked isIonDrone; its species stays the CrewDrone type string `battle` (the vanilla
        // IonDrone builds a battle CrewDrone with an IonDroneAnimation), which MV's hyperspace.xml defines "for ion intruder".
        override val hsSpecies: String
            get() = if (isIonIntruder && xyz.znix.xftl.hs.weapons.HsDrones.customRace(type.name) == null) "battle" else codename

        init {
            if (isIonIntruder && xyz.znix.xftl.hs.HS.active) {
                // AbstractCrew's constructor already read the maximum health, as the species' race: a `boarder_ion` race
                // starts over with its own, here and when a save builds this body.
                val extend = xyz.znix.xftl.hs.crew.HsCrew.ex(this)
                extend.isIonDrone = true
                extend.clearStatCache()
                health = maxHealth
            }
        }
        // CrewMember::CanSabotage is 1 for the IonDrone too, and its animation only charges its
        // pulse while sabotaging (animation state 7, IonDroneAnimation update 0x440490).
        override val canSabotage: Boolean get() = hsFlag(xyz.znix.xftl.hs.stat.CrewStat.CAN_SABOTAGE)?.let { it && mode == SlotType.INTRUDER } ?: true
        override val sabotageDamagesSystem: Boolean get() = !isIonIntruder
        override val doorAttackMultiplier: Int get() = if (isIonIntruder) 4 else 1

        /**
         * IonDrone::lastRoom (+0x938): -1 from the constructor (1.6.14 0x43f2f0), then the room of the last pulse
         * (IonDrone::GetRoomDamage 0x4398a0 writes iRoomId when the animation's FireShot is ready). It is not saved:
         * a loaded drone is built anew.
         */
        var lastRoom: Room? = null

        // IonDrone::BlockRoom (0x439890) returns lastRoom; BoarderDrone keeps CrewMember's -1. Hyperspace's
        // CrewDrone::_HS_BlockRoom (DroneVTable.cpp) answers the same for its ion drones.
        override val blockRoom: Room? get() = if (isIonIntruder) lastRoom else null

        // The IonDrone constructor sets BoardingGoal::damageType to 1.
        override val ionBoardingGoal: Boolean get() = isIonIntruder
        override val attackDamageMult: Float get() = hsStat(xyz.znix.xftl.hs.stat.CrewStat.DAMAGE_MULTIPLIER) ?: 1.2f

        override val vanillaMaxHealth: Float get() = if (isIonIntruder) 125f else 150f

        // The pulse cadence is IonDroneAnimation's, see IonPulseClock.
        val ionClock = IonPulseClock()

        // HS controllableIonDroneFix applies to the player's ion intruders (iShipId == 0). Decided on the first
        // update: the pawn may be built (or loaded) before its owner ship is set; a loaded clock knows its mode.
        private var hsIonChecked = false

        private fun hsIonCheck() {
            hsIonChecked = true
            if (ionClock.hsMode || !xyz.znix.xftl.hs.HS.active || !isIonIntruder) return
            val cfg = xyz.znix.xftl.hs.HS.cfg()
            if (cfg.controllableIonDroneFix && ownerShip.isPlayerShip)
                ionClock.hsInit(cfg.controllableIonDroneDelay, cfg.controllableIonDroneDelayInitial)
        }

        private val isSabotagingIon: Boolean
            get() {
                val system = room.system
                return pathingTarget == null && system != null && !system.broken
            }

        fun tickIon(dt: Float) {
            if (ionClock.hsMode) return // CrewDrone::OnLoop drives it, see update
            if (ionClock.tick(dt, isSabotagingIon))
                room.ship.sys.sounds.getSampleOrWarn("ionBoarderCharge")?.play()
        }

        override fun update(dt: Float) {
            if (!hsIonChecked && xyz.znix.xftl.hs.HS.active) hsIonCheck()
            super.update(dt)
            // CrewDrone::OnLoop (HS controllableIonDroneFix) runs every frame, power-up animation included; an
            // unpowered ion drone loses its timer and charge.
            if (!ionClock.hsMode) return
            if (!drone.isPowered) { ionClock.hsReset(); return }
            if (ionClock.hsTick(dt, isSabotagingIon, currentAction == AbstractCrew.Action.ATTACKING_DOOR, pathingTarget != null, true))
                room.ship.sys.sounds.getSampleOrWarn("ionBoarderCharge")?.play()
        }

        /** The pulse due this loop (Hyperspace): its crew pass after the crew loop takes it ([hsTakeRoomDamage]). */
        var ionPulseDue = false

        override val hsOverridesRoomDamage: Boolean get() = isIonIntruder

        override fun hsTakeRoomDamage(): xyz.znix.xftl.weapons.Damage? {
            if (!ionPulseDue) return null
            ionPulseDue = false
            val pulse = takeIonPulse() ?: return null
            room.ship.playCentredAnimation(room.ship.sys.animations["stun_spark_big"], room.pixelCentre)
            return pulse
        }

        /** IonDrone::GetRoomDamage taking a ready pulse: lastRoom, ionHit1, and the pulse's Damage; null when not ready. */
        private fun takeIonPulse(): xyz.znix.xftl.weapons.Damage? {
            val system = room.system ?: return null
            if (system.broken || !ionClock.isReady) return null

            ionClock.fired()
            lastRoom = room
            room.ship.sys.sounds.getSampleOrWarn("ionHit1")?.play()
            return ionPulseDamage(drone.ownerShip)
        }

        /** The crew loop without Hyperspace: a ready pulse through DamageArea at the drone, forced ([Ship.crewDamageArea]). */
        fun fireIonIfReady(): Boolean {
            val pulse = takeIonPulse() ?: return false
            val ship = room.ship
            val sparkAt = room.pixelCentre
            ship.crewDamageArea(getPixelPositionCentre(), pulse)
            ship.playCentredAnimation(ship.sys.animations["stun_spark_big"], sparkAt)
            return true
        }
        override fun saveToXML(elem: Element, refs: ObjectRefs) {
            super.saveToXML(elem, refs)
            ionClock.save(elem)
        }
        override fun loadFromXML(elem: Element, refs: RefLoader) {
            super.loadFromXML(elem, refs)
            ionClock.load(elem)
        }
    }

    companion object {
        /** A pod's speed when its blueprint names none: the vanilla boarding drones' 18. */
        const val VANILLA_POD_SPEED = 18

        /**
         * IonDrone::GetRoomDamage (1.6.9 0x4374b0), which ShipManager::UpdateCrewmembers asks every crew member for
         * and hands to DamageArea at the crew member's position: once the animation's FireShot is ready, a Damage of
         * 3 ion and a 6 s stun (iStun), owned by the drone's ship, not friendly fire. So the pulse is a whole area
         * hit: ion armour rolls, the ion number shows, and only crew not of the drone's ship are stunned.
         */
        fun ionPulseDamage(owner: Ship): xyz.znix.xftl.weapons.Damage = xyz.znix.xftl.weapons.Damage().also {
            it.ionDamage = 3
            it.stunDuration = 6f
            it.ownerShip = owner
            it.friendlyFire = false
            // as scripts see it: owned by the drone's ship, no friendly fire, no self id
            it.hsOwnerId = xyz.znix.xftl.hs.crew.HsCrew.shipIdOf(owner)
            it.hsFriendlyFire = false
        }
    }
}
