package xyz.znix.xftl.game

import xyz.znix.xftl.AnimationSpec
import xyz.znix.xftl.VisualRandom
import xyz.znix.xftl.rendering.Graphics

/**
 * ArmamentBox::hackAnimation (+0xa8), 1.6.14 (the same in 1.6.9; Hyperspace leaves it alone), the sparks over a weapon or
 * drone box in the HUD while its armament is hacked:
 * - ArmamentBox's constructor (0x50cfd0): GetAnimation("stun_spark_big") (10 frames of 70 x 70, 1 s) at (0, 0), not
 *   mirrored, MaskY(0, 39); the columns stay the frame's 70.
 * - ArmamentBox::OnLoop (0x50bab0), run for every box each frame by ArmamentControl::OnLoop (0x56ff00) from CommandGui::OnLoop,
 *   so while paused too, by the frame's time: GetHacked() (WeaponBox 0x506a30, DroneBox 0x56d710: the box's weapon or
 *   drone with an iHackLevel above 1; never an empty box) starts a stopped animation (Animation::Start(true)), otherwise
 *   it stops (AnimationTracker::Stop(false)); then Animation::Update (no loop: done past 1 s). One that is done moves and
 *   starts again: bAlwaysMirror = rand() & 1, position (rand() % 25, 0), MaskY(rand() % 31, 39), MaskX(0, 69). A new pulse
 *   starts where the last cycle was.
 * - ArmamentBox::OnRender (0x50b2b0): after RenderBox (all the box's contents) while GetHacked(), Animation::OnRender at
 *   alpha 1 from the box's location (the weapon box's starts 8 px left of its slot): a quad of the mask's size at the
 *   position showing the frame's columns 0 until the mask's width and the mask's rows counted from the strip's bottom
 *   (Animation 0x5bc060), flipped across when mirrored.
 * The original draws its three picks from its one shared stream; here they come from [VisualRandom], as every pick that only
 * shows does, so the sparks never move a combat or generation draw.
 */
class ArmamentHackSparks {
    /** hackAnimation.tracker.running. */
    var running = false
        private set

    /** hackAnimation.tracker.current_time. */
    var time = 0f
        private set

    /** hackAnimation.tracker.done. */
    var done = true
        private set

    /** hackAnimation.currentFrame. */
    var frame = 0
        private set

    /** hackAnimation.position. */
    var x = 0f
        internal set
    var y = 0f
        internal set

    /** hackAnimation.bAlwaysMirror. */
    var mirror = false
        internal set

    /** mask_x_size: -1 for the frame's whole width (GetAnimation's) until the first cycle ends, 69 after. */
    var maskW = -1
        private set

    /** mask_y_pos and mask_y_size: rows counted up from the frame's bottom. */
    var maskYPos = 0
        internal set
    val maskH: Int get() = ROWS

    /** Animation::Start(true). */
    private fun start() {
        done = false
        running = true
        time = 0f
        frame = 0
    }

    /** AnimationTracker::Stop(false). */
    private fun stop() {
        running = false
        time = 0f
    }

    /** Animation::Update of the unlooped animation. */
    private fun advance(dt: Float, spec: AnimationSpec?) {
        val duration = spec?.totalTime ?: 1f
        val frames = spec?.length ?: 1
        if (running) {
            time += dt
            if (time > duration) {
                done = true
                time = duration
            }
        }
        frame = if (!running || duration <= 0f) 0 else ((time / duration) * frames).toInt().coerceIn(0, frames - 1)
    }

    /** ArmamentBox::OnLoop's part for the sparks, [hacked] being the box's GetHacked(). */
    fun loop(dt: Float, hacked: Boolean, spec: AnimationSpec?) {
        if (hacked) {
            if (!running) start()
        } else {
            stop()
        }
        advance(dt, spec)
        if (running && done) {
            mirror = VisualRandom.nextBoolean()
            x = VisualRandom.nextInt(25).toFloat()
            y = 0f
            maskYPos = VisualRandom.nextInt(31)
            maskW = 69
            start()
        }
    }

    /** ArmamentBox::OnRender's part: the current frame from the box's location ([boxX], [boxY]). */
    fun render(g: Graphics, game: InGameState, spec: AnimationSpec, boxX: Int, boxY: Int) {
        val image = spec.spriteAt(game, frame.coerceIn(0, spec.length - 1))
        val w = (if (maskW < 0) spec.sheet.frameWidth else maskW).toFloat()
        val h = maskH.toFloat()
        val top = spec.sheet.frameHeight - maskYPos - h
        val left = boxX + x
        val upper = boxY + y
        image.draw(left, upper, left + w, upper + h, if (mirror) w else 0f, top, if (mirror) 0f else w, top + h)
    }

    companion object {
        const val SPARKS = "stun_spark_big"

        /** MaskY's size: the box's height. */
        const val ROWS = 39
    }
}
