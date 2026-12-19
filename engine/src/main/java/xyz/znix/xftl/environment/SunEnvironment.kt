package xyz.znix.xftl.environment

import org.jdom2.Element
import xyz.znix.xftl.Constants
import xyz.znix.xftl.Ship
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.random
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rollChance
import xyz.znix.xftl.savegame.SaveUtil
import xyz.znix.xftl.sector.Beacon
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.weapons.Damage
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

class SunEnvironment(game: InGameState, beacon: Beacon) : AbstractEnvironment(game, beacon) {
    override val type: Beacon.EnvironmentType get() = Beacon.EnvironmentType.SUN

    private val sunImage = game.getImg("img/stars/planet_sun1.png")
    private val glowImage = game.getImg("img/stars/planet_sun2.png")

    private val warningSound = game.sounds.getSample("environWarning")
    private val flareSound = game.sounds.getSample("solarFlare")

    // Time since we jumped into the level
    private var time = 0f

    private var nextFlareTime = 0f
    private var lastFlareTime = -100f // Don't show a flare as we jump in
    private var hasPlayedSound = false
    private var hasPlayedWarning = false

    val showWarning: Boolean get() = (nextFlareTime - time) < 5f

    init {
        // SpaceManager::SetSun (native 1.6.9 0x416fb0) starts TimerHelper on the generation stream.
        prepareNextFlare(ftl.browser.NativeRandom)
    }

    /**
     * SpaceManager::OnRenderForeground (1.6.14 0x419e30): the sun and its glows take the planet's place; the beacon's
     * backdrop stays behind them (SetFireLevel 0x418ae0 leaves it) and the background fleet comes after.
     */
    override fun renderForegroundArt(g: Graphics, ps: Colour) {
        // The sun and its glows are SpaceManager's foreground, drawn at the jump's planet scale.
        browserDrawLog?.add("sun" to sunImage)
        g.pushTransform()
        game.applyJumpScene(g)

        val backGlow = alphaCycle(7f, 0.1f, 1f)
        val frontGlow = alphaCycle(10f, 0.05f, 0.4f)
        val sunOpacity = alphaCycle(5f, 0.7f, 1f)

        glowImage.draw(
            0f, 0f,
            1000f, 1000f,
            Colour(ps.r, ps.g, ps.b, backGlow)
        )

        g.pushTransform()
        g.translate(100f, 109f)
        g.rotate(sunImage.width / 2f, sunImage.height / 2f, 132f)
        sunImage.draw(
            0f, 0f,
            Colour(ps.r, ps.g, ps.b, sunOpacity)
        )
        g.popTransform()

        glowImage.draw(
            0f, 0f,
            1000f, 1000f,
            Colour(1f, 1f, 1f, frontGlow)
        )
        g.popTransform()

        if (game.debugFlags.showSunTimer.set) {
            game.getFont("HL2", 2f).drawString(
                550f, 20f,
                "Flare in " + (nextFlareTime - time),
                Colour.white
            )
        }
    }

    override fun nativeFlashOpacity(): Float {
        // Find how long it's been since/until the middle of this flare
        val timeFromLast = time - lastFlareTime
        val timeToNext = nextFlareTime - time
        val flareTimer = min(timeFromLast, timeToNext)

        // The flare is 1sec long in total, 0.5sec on either side.
        val progress = 1 - flareTimer / 0.5f
        if (progress < 0)
            return 0f

        // The alpha is the cube of how far we are from the flare
        return progress.pow(3)
    }

    override val flashFilter: Colour get() = Constants.SOLAR_FLARE_FILTER

    /** The checks: the next flare [seconds] away, its warning and sound counted as played. */
    internal fun diagnosticFlareIn(seconds: Float) {
        nextFlareTime = time + seconds
        hasPlayedSound = seconds < 1.2f
        hasPlayedWarning = showWarning
    }

    override fun update(dt: Float) {
        super.update(dt)

        time += dt

        val timeToFlare = nextFlareTime - time
        if (timeToFlare < 1.2f && !hasPlayedSound) {
            flareSound.play()
            xyz.znix.xftl.game.GameHaptics.moment(xyz.znix.xftl.game.GameHaptics.SOLAR_FLARE)
            hasPlayedSound = true
        }
        if (showWarning && !hasPlayedWarning) {
            warningSound.play()
            hasPlayedWarning = true
        }
        if (timeToFlare < 0f) {
            lastFlareTime = nextFlareTime

            dealFlareDamage(game.player)
            game.enemy?.let { dealFlareDamage(it) }
            prepareNextFlare()
        }
    }

    private fun alphaCycle(period: Float, min: Float, max: Float): Float {
        // Triangle wave
        val progress = time.rem(period) / period
        val changing = when {
            progress < 0.5f -> progress * 2
            else -> 2 - progress * 2
        }

        return min + changing * (max - min)
    }

    private fun prepareNextFlare(random: Random = ftl.browser.BrowserRandom) {
        // TimerHelper::ResetMinMax(28000, 34000), Start(-1): millisecond resolution, upper bound excluded.
        // Later flares follow real-time frames and use the engine's combat stream.
        nextFlareTime = time + (28000 + random.nextInt(6000)) / 1000f
        hasPlayedSound = false
        hasPlayedWarning = false
    }

    private fun dealFlareDamage(ship: Ship) {
        // ShipManager::SunDamage (0x4a4e80) returns at once for a ship in its jump (GetIsJumping, bJumping).
        if (ship.browserJumping) return
        val normalShieldUp = ship.shields?.activeShields?.let { it > 0 } ?: false
        val hasShields = ship.superShield > 0 || normalShieldUp

        if (ship.rooms.isEmpty()) return

        // ShipManager::SunDamage (0x4a4e80): random32() is drawn first in any case; without shields the count is
        // that % 4 + 3, behind shields it is a second draw % 2 + 1.
        val r = ftl.browser.BrowserRandom
        val first = r.nextBits(31)
        val numFires = if (hasShields) r.nextBits(31) % 2 + 1 else first % 4 + 3

        // The fires go out in chunks of random32() % 2 + 1 (just one, undrawn, when one fire is left), each to the
        // room random32() % rooms (drawn after the chunk), counted per room: Spreader_Fire::StartInRoom(room, chunk).
        val firesInRoom = IntArray(ship.rooms.size)
        var placed = 0
        while (placed < numFires) {
            val chunk = if (placed != numFires - 1) r.nextBits(31) % 2 + 1 else 1
            val index = r.nextBits(31) % ship.rooms.size
            placed += chunk
            firesInRoom[index] += chunk
            ship.rooms[index].startFires(chunk)
        }

        // Then every room rolls once (random32() % 100 < fires * 33, so a room without fires draws too) for one
        // point of system damage and one of hull, applied directly (no armour or casing rolls, no crew damage).
        for ((index, room) in ship.rooms.withIndex()) {
            val fires = firesInRoom[index]
            if (r.nextBits(31) % 100 >= fires * 33)
                continue
            if (ship.sys.debugFlags.noDmg.set)
                continue

            room.system?.dealDamage(1, 0)
            ship.health -= 1
            room.showDamageText(1, Colour.white, null)
        }
    }

    override fun saveToXML(elem: Element) {
        super.saveToXML(elem)

        SaveUtil.addAttrFloat(elem, "sunTimer", time)
        SaveUtil.addAttrFloat(elem, "nextFlare", nextFlareTime)
        SaveUtil.addAttrFloat(elem, "lastFlare", lastFlareTime)
    }

    override fun loadFromXML(elem: Element) {
        super.loadFromXML(elem)

        time = SaveUtil.getAttrFloat(elem, "sunTimer")
        nextFlareTime = SaveUtil.getAttrFloat(elem, "nextFlare")
        lastFlareTime = SaveUtil.getAttrFloat(elem, "lastFlare")
        hasPlayedSound = (nextFlareTime - time) < 1.2f
        hasPlayedWarning = showWarning
    }
}
