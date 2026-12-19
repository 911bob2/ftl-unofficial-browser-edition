package xyz.znix.xftl.layout

import xyz.znix.xftl.AnimationSpec
import xyz.znix.xftl.VisualRandom
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.rendering.Graphics

/**
 * A room's hack effects, Room::stunSparks and Room::consoleSparks (1.6.14; Hyperspace leaves them alone):
 * - The room's constructor (0x472790): stunSparks = GetAnimation("stun_spark_big") (10 frames of 70 x 70, 1 s, not
 *   looped), MaskX(0, 35) when the room is one cell wide or tall; consoleSparks = GetAnimation("hacked_console") (7 frames
 *   of 35 x 35, 1 s), SetLoop(true, 0) and Start(true): it runs from the room's creation on.
 * - ShipManager::OnLoop (0x4abd40, game time) sets each room from its system every loop: iHackLevel (Ship 0x48c570) to the
 *   system's iHackEffect while bUnderAttack (0 otherwise; every room is cleared first), and fHacked (Ship::RoomHacked
 *   0x48c690) to 1000 while bUnderAttack with an iHackEffect above 1, else 0. The hacking system's loop (0x62dc80) holds
 *   both on the system its drone sits on while it has power: 1, 2 during the pulse ([AbstractSystem.underAttackHackLevel]).
 * - Room::OnLoop (0x476bc0, from Ship::OnLoop in ShipManager::OnLoop, so not while paused): consoleSparks.Update; then
 *   fHacked (or bStunning, which nothing sets) starts a stopped stunSparks (Animation::Start(true)), else it stops
 *   (AnimationTracker::Stop(false)); stunSparks.Update. One that is done picks MaskX(rand() % 35, 35) in a room one cell
 *   wide or tall, else currentSparkRotation = rand() % 4 * 90, then bAlwaysMirror = rand() & 1, and starts again. A new
 *   hack starts with the last cycle's placement.
 * - The original draws these picks from its one shared stream; here they come from [VisualRandom], as every pick that only
 *   shows does, so the sparks never move a combat or generation draw.
 */
class RoomHackSparks(narrow: Boolean) {
    /** stunSparks.tracker.running. */
    var running = false
        private set

    /** stunSparks.tracker.current_time. */
    var time = 0f
        private set

    /** stunSparks.tracker.done. */
    var done = true
        private set

    /** stunSparks.currentFrame. */
    var frame = 0
        private set

    /** stunSparks.mask_x_pos: the left of its 35 columns, or -1 for the frame's whole width (never masked). */
    var maskX = if (narrow) 0 else -1
        internal set

    /** Room::currentSparkRotation, in degrees. */
    var rotation = 0
        internal set

    /** stunSparks.bAlwaysMirror. */
    var mirror = false
        internal set

    /** Room::iHackLevel: the system's iHackEffect while bUnderAttack. */
    var hackLevel = 0
        private set

    /** Room::fHacked above 0: the room is under a hack pulse. */
    val hacked: Boolean get() = hackLevel >= 2

    /** consoleSparks.tracker.current_time, looping since the room was made. */
    var consoleTime = 0f
        internal set

    /** consoleSparks.currentFrame. */
    var consoleFrame = 0
        private set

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

    private fun frameOf(t: Float, spec: AnimationSpec?): Int {
        val duration = spec?.totalTime ?: 1f
        val frames = spec?.length ?: 1
        return if (duration <= 0f) 0 else ((t / duration) * frames).toInt().coerceIn(0, frames - 1)
    }

    /** Animation::Update of the looped consoleSparks (AnimationTracker 0x5ba8e0: one loop at the end, then from 0). */
    private fun advanceConsole(dt: Float, spec: AnimationSpec?) {
        val duration = spec?.totalTime ?: 1f
        if (consoleTime == duration) consoleTime = 0f
        consoleTime += dt
        if (consoleTime > duration) consoleTime = duration
        consoleFrame = frameOf(consoleTime, spec)
    }

    /** Animation::Update of the unlooped stunSparks. */
    private fun advance(dt: Float, spec: AnimationSpec?) {
        val duration = spec?.totalTime ?: 1f
        if (running) {
            time += dt
            if (time > duration) {
                done = true
                time = duration
            }
        }
        frame = if (!running) 0 else frameOf(time, spec)
    }

    /**
     * ShipManager::OnLoop's part for the room ([level], its system's [AbstractSystem.underAttackHackLevel]) and Room::OnLoop's
     * for the sparks; [narrow] is a room one cell wide or tall.
     */
    fun loop(dt: Float, level: Int, narrow: Boolean, stunSpec: AnimationSpec?, consoleSpec: AnimationSpec?) {
        hackLevel = level
        advanceConsole(dt, consoleSpec)
        if (hacked) {
            if (!running) start()
        } else {
            stop()
        }
        advance(dt, stunSpec)
        if (running && done) {
            if (narrow) maskX = VisualRandom.nextInt(MASK)
            else rotation = VisualRandom.nextInt(4) * 90
            mirror = VisualRandom.nextBoolean()
            start()
        }
    }

    /**
     * Room::OnRenderComputer's part (0x475e10, from Ship::OnRenderSystem in ShipManager::OnRender's system loop, for a room
     * in sight): consoleSparks at the console's cell, turned as the console about the cell's middle (translate 17.5, 17.5,
     * rotate, translate -17.5, -17.5), while iHackLevel is above 0. The caller has moved to the cell and turned.
     */
    fun renderConsole(game: InGameState, spec: AnimationSpec, x: Float, y: Float) {
        if (hackLevel <= 0) return
        spec.spriteAt(game, consoleFrame.coerceIn(0, spec.length - 1)).draw(x, y)
    }

    /**
     * The room's part of Ship::OnRenderSparks (0x48da00 -> 0x475a50, after the walls, doors and system icons and before
     * the crew, whether or not the room is in sight): while fHacked, stunSparks from the room's corner ([x], [y]), the
     * room [w] x [h] pixels: in a room one cell tall turned -90 degrees about (0, 35) so the 35 x 70 strip lies along it,
     * then turned by currentSparkRotation about the room's middle (whole pixels). The mask's columns from mask_x_pos, the
     * frame's 70 rows, flipped across when mirrored.
     */
    fun renderStun(g: Graphics, game: InGameState, spec: AnimationSpec, x: Int, y: Int, w: Int, h: Int) {
        if (!hacked) return
        val image = spec.spriteAt(game, frame.coerceIn(0, spec.length - 1))
        val fw = spec.sheet.frameWidth.toFloat()
        val fh = spec.sheet.frameHeight.toFloat()
        val left = if (maskX < 0) 0f else maskX.toFloat()
        val width = if (maskX < 0) fw else MASK.toFloat()
        g.pushTransform()
        g.translate(x.toFloat(), y.toFloat())
        if (h == MASK) {
            g.translate(0f, MASK.toFloat())
            g.rotate(0f, 0f, -90f)
        }
        g.translate((w / 2).toFloat(), (h / 2).toFloat())
        g.rotate(0f, 0f, rotation.toFloat())
        g.translate((-w / 2).toFloat(), (-h / 2).toFloat())
        image.draw(0f, 0f, width, fh, if (mirror) left + width else left, 0f, if (mirror) left else left + width, fh)
        g.popTransform()
    }

    companion object {
        const val STUN = "stun_spark_big"
        const val CONSOLE = "hacked_console"

        /** MaskX's size, a cell's 35 pixels. */
        const val MASK = 35
    }
}
