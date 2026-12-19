package xyz.znix.xftl.drones

import org.jdom2.Element
import xyz.znix.xftl.Ship
import xyz.znix.xftl.f
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.savegame.ObjectRefs
import xyz.znix.xftl.savegame.RefLoader
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.weapons.DroneBlueprint

class HullRepairDrone(type: DroneBlueprint) : AbstractExternalDrone(type, false) {
    override val flightController = CombatFlightController(this)

    private lateinit var offImage: Image
    private lateinit var onImage: Image

    private lateinit var repairWave: Image

    // Unlike FTL, we don't run the animation when paused.
    // It's unlikely anyone cares, and it's very slightly easier.
    private var animationProgress: Float = 0f

    private var stopTimer: Float = 0f

    // The hull points this drone will provide before being destroyed;
    // SpaceDrone::SetDeployed rolls 3 + rand % 3 per deployment.
    internal var remainingRepairs = (3..5).random(ftl.browser.BrowserRandom)

    /** ShipRepairDrone::repairBeams: how far out each wave is. */
    internal val hsWaves = ArrayList<Any?>()

    override fun onInit() {
        offImage = game.getImg("img/ship/drones/${type.droneImage}_base.png")
        onImage = game.getImg("img/ship/drones/${type.droneImage}_on.png")
        // There's also a charged image, but it's the same as the on image.

        repairWave = game.getImg("img/effects/drone_ship_repair_wave.png")

        flightController.onReachedDestination = this::onReachedDestination
    }

    override fun onRender(g: Graphics) {
        if (isRunning && flightController.paused) {
            val colour = Colour(Colour.white)

            // This animation is guessed and measured from FTL, it's
            // not properly reverse-engineered out.

            val numSteps = 4
            for (i in 0 until numSteps) {
                val progress = i.f / numSteps + (animationProgress / numSteps)

                g.pushTransform()

                g.translate(0f, -100f * progress)

                g.scale(progress, progress)
                g.nativeNearest()

                colour.a = 1 - progress

                g.rotate(0f, 0f, 90f)
                drawCentred(repairWave, colour)
                g.popTransform()
            }
        }

        val image = if (isRunning) onImage else offImage
        drawCentred(image)
    }

    override fun update(dt: Float) {
        super.update(dt)

        // HullRepairDrone::OnLoop (0x428b80): a drone that is no longer
        // powered (or has used up its repairs) is marked destroyed without
        // the rebuild timer or an explosion, and DroneSystem::OnLoop
        // (0x639a50) then undeploys it, so it needs a new drone part.
        if (!isPowered) {
            removeInstance()
            return
        }

        if (!isRunning)
            return

        if (!flightController.paused) {
            animationProgress = 0f
            return
        }

        // Each wave climbs 0.02 of its way per 1/60 s; a new one starts once the last is a quarter of the way out.
        val duration = 0.25f / 1.2f
        animationProgress = (animationProgress + dt / duration).rem(1f)
        for (i in hsWaves.indices) hsWaves[i] = (hsWaves[i] as Double) + 1.2 * dt
        if (hsWaves.isNotEmpty() && (hsWaves[0] as Double) >= 1.0) hsWaves.removeAt(0)
        if (hsWaves.isEmpty() || (hsWaves.last() as Double) >= 0.25) hsWaves.add(0.6 * dt)

        stopTimer -= dt

        if (stopTimer <= 0) {
            targetShip.health++
            flightController.paused = false
            remainingRepairs--

            if (remainingRepairs <= 0) {
                removeInstance()
            }
        }
    }

    private fun onReachedDestination() {
        flightController.paused = true
        stopTimer = 0.5f
    }

    override fun saveToXML(elem: Element, refs: ObjectRefs) {
        super.saveToXML(elem, refs)

        SaveUtil.addAttrFloat(elem, "animation", animationProgress)
        SaveUtil.addAttrFloat(elem, "stopTimer", stopTimer)
        SaveUtil.addAttrInt(elem, "remainingRepairs", remainingRepairs)
    }

    override fun loadFromXML(elem: Element, refs: RefLoader, containingShip: Ship) {
        super.loadFromXML(elem, refs, containingShip)

        animationProgress = SaveUtil.getAttrFloat(elem, "animation")
        stopTimer = SaveUtil.getAttrFloat(elem, "stopTimer")
        remainingRepairs = SaveUtil.getAttrInt(elem, "remainingRepairs")
    }
}
