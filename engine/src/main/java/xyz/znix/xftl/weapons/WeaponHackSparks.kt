package xyz.znix.xftl.weapons

import xyz.znix.xftl.AnimationSpec
import xyz.znix.xftl.VisualRandom
import xyz.znix.xftl.rendering.Graphics

/**
 * WeaponAnimation::hackSparks (+0x3d4) and iHackLevel (+0x3d0), 1.6.14, the sparks on a hacked weapon's launcher:
 * - OnInit (0x45fc10): AnimationControl::GetAnimation("stun_spark_big") (10 frames of 70 x 70, 1 s), at (0, 0), not
 *   mirrored, masked to the launcher's frame: MaskX(0, min(70, w)), MaskY(0, min(70, h)).
 * - SetHacked (0x460d60, from ProjectileFactory::SetHacked 0x40cc80): the level; at 0 or below the tracker stops
 *   (AnimationTracker::Stop(false) 0x5bbef0: not running, time 0). The weapons system calls it before its weapons' Update
 *   (WeaponSystem::OnLoop 0x637190, at 0x63727d), the artillery after (ArtillerySystem::OnLoop 0x634f20, at
 *   0x634fd5).
 * - Update (0x4609e0, the end of ProjectileFactory::Update 0x40dc80): with the level above 1 and bPowered (+0xe8, which
 *   SetPowered sets after Update: the launcher's power one Update ago) a stopped animation starts (Animation::Start(true)
 *   0x5bbc90) and it advances (Animation::Update 0x5bb8e0: the time by the frame's, done past 1 s, no loop); else it
 *   stops. One that is done starts again at once in a new place: y = -(rand() % (h - w)) when the launcher is taller
 *   than wide, bAlwaysMirror = rand() & 1, the masks again (0x460ae9).
 * - OnRender (0x461690): while it runs, Animation::OnRender (0x5bc470) at alpha 1 after the launcher, its charge image
 *   and boost lights, in the launcher's own frame (the mount's slide and turn, not the launcher's mirror): the frame's
 *   left min(70, w) columns and bottom min(70, h) rows (a mask's rows count from the strip's bottom) at the position,
 *   flipped across when mirrored (GL_CreateImagePartialPrimitive 0x5b70e0 swaps u).
 * ShipManager::OnLoop stops them on a ship that has lost its hull (SetHacked(0), 0x4abd40).
 *
 * The original draws its two picks from its one shared stream; here they come from [VisualRandom], as every pick that
 * only shows does (see FTLAnimation.randomFrames), so the sparks never move a combat or generation draw.
 */
class WeaponHackSparks(private val weapon: AbstractWeaponInstance) {
    /** WeaponAnimation::iHackLevel: the last SetHacked. */
    var level = 0
        private set

    /** hackSparks.tracker.running (+0x404). */
    var running = false

    /** hackSparks.tracker.current_time. */
    var time = 0f

    /** hackSparks.tracker.done. */
    var done = true

    /** hackSparks.currentFrame. */
    var frame = 0
        private set

    /** hackSparks.position (+0x410): x stays 0 unless a script writes it. */
    var x = 0f
    var y = 0f

    /** hackSparks.bAlwaysMirror (+0x458). */
    var mirror = false

    /** hackSparks.mask_x_size / mask_y_size (mask_x_pos and mask_y_pos stay 0). */
    var maskW = 0
        private set
    var maskH = 0
        private set

    /** WeaponAnimation::bPowered (+0xe8): the launcher's power at its last Update. */
    private var powered = false

    private val spec: AnimationSpec? get() = weapon.ship.sys.animations.getOrNull(SPARKS)

    private val duration: Float get() = spec?.totalTime ?: 1f

    private val frameCount: Int get() = spec?.length ?: 1

    init {
        mask()
    }

    /** MaskX(0, min(spark w, launcher w)), MaskY(0, min(spark h, launcher h)) (fScale 1 for both). */
    private fun mask() {
        val sheet = weapon.animation.sheet
        val s = spec?.sheet
        maskW = minOf(s?.frameWidth ?: 70, sheet.frameWidth)
        maskH = minOf(s?.frameHeight ?: 70, sheet.frameHeight)
    }

    /** WeaponAnimation::SetHacked. */
    fun setHacked(level: Int) {
        this.level = level
        if (level <= 0) stop()
    }

    /** AnimationTracker::Stop(false). */
    private fun stop() {
        running = false
        time = 0f
    }

    /** Animation::Start(true). */
    private fun start() {
        done = false
        running = true
        time = 0f
        frame = 0
    }

    /** Animation::Update of a running, unlooped animation. */
    private fun advance(dt: Float) {
        if (running) {
            time += dt
            if (time > duration) {
                done = true
                time = duration
            }
        }
        frame = if (!running || duration <= 0f) 0 else ((time / duration) * frameCount).toInt().coerceIn(0, frameCount - 1)
    }

    /** WeaponAnimation::Update's part for the sparks, then the SetPowered that follows it. */
    fun update(dt: Float) {
        if (level > 1 && powered) {
            if (!running) start()
            advance(dt)
            if (running && done) restart()
        } else {
            stop()
            advance(dt)
        }
        powered = weapon.isPowered
    }

    private fun restart() {
        mask()
        val sheet = weapon.animation.sheet
        val d = sheet.frameHeight - sheet.frameWidth
        if (d > 0) {
            x = 0f
            y = -VisualRandom.nextInt(d).toFloat()
        }
        mirror = VisualRandom.nextBoolean()
        start()
    }

    /**
     * Draws the running sparks over the launcher, in the frame the launcher was drawn in at (0, 0): [mountMirror] is the
     * mount's mirror, which the port draws with a flipped frame while the original only flips the launcher's picture.
     */
    fun render(g: Graphics, mountMirror: Boolean) {
        if (!running) return
        val spec = spec ?: return
        val image = spec.spriteAt(weapon.ship.sys, frame.coerceIn(0, spec.length - 1))
        val w = maskW.toFloat()
        val h = maskH.toFloat()
        val top = spec.sheet.frameHeight - h
        g.pushTransform()
        if (mountMirror) {
            g.translate(weapon.animation.sheet.frameWidth.toFloat(), 0f)
            g.scale(-1f, 1f)
        }
        image.draw(x, y, x + w, y + h, if (mirror) w else 0f, top, if (mirror) 0f else w, top + h)
        g.popTransform()
    }

    companion object {
        const val SPARKS = "stun_spark_big"
    }
}
