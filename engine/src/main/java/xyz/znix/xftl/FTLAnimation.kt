package xyz.znix.xftl

import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.rendering.Colour
import xyz.znix.xftl.rendering.Image
import xyz.znix.xftl.rendering.Renderable

class FTLAnimation(
    private val game: InGameState,
    val spec: AnimationSpec,
    var loop: Boolean,
    val speed: Float,
    val backwards: Boolean
) : Renderable {
    val sprites: List<Image> = (0 until spec.length).map { spec.spriteAt(game, it) }

    val width: Int = if (spec.blank) spec.sheet.frameWidth else sprites[0].width
    val height: Int = if (spec.blank) spec.sheet.frameHeight else sprites[0].height

    var timer: Float = 0f
        set(value) {
            field = value
            updateImage()
        }

    val isStopped: Boolean get() = timer >= duration && !loop

    val frameCount: Int get() = spec.length

    var isPaused: Boolean = false

    var frame: Int = -1
        private set

    /**
     * Show a random frame, never the one on screen, each time the timer moves on to the next frame, instead of the
     * frames in order: the original's Animation::Update (0x5bb8e0) does this for an animation with its random-frames
     * flag (+0x74), which CrewAnimation's constructor (0x483d70) sets on the four typing strips. So a crew member
     * at a console shows the typing frames in no fixed order, always a new one.
     * The picks come from [VisualRandom]: the original draws them from its one shared stream, which the port keeps
     * for generation only (see ftl.browser.NativeRandom), so the frames shown never move a combat or event draw.
     */
    var randomFrames: Boolean = false

    /** The frame the timer points at, which [frame] follows unless [randomFrames] is set. */
    private var timerFrame: Int = -1

    var duration: Float = spec.totalTime
        set(value) {
            field = value
            updateImage()
        }

    val currentFrame: Image get() = sprites[frame]

    init {
        // Initialise the current index and frame
        updateImage()
    }

    fun update(dt: Float) {
        if (isPaused) {
            return
        }

        timer += dt * speed

        if (timer >= duration) {
            when {
                loop -> timer -= duration
                else -> timer = duration
            }
        }
    }

    private fun updateImage() {
        val effectiveTimer = if (backwards) duration - timer else timer
        val progress = effectiveTimer / duration // 0-1 progress through the animation
        val index = (frameCount * progress).toInt().coerceIn(0 until frameCount)
        if (!randomFrames || timerFrame == -1) {
            frame = index
        } else if (index != timerFrame && frameCount >= 2) {
            var pick: Int
            do {
                pick = VisualRandom.nextInt(frameCount)
            } while (pick == frame)
            frame = pick
        }
        timerFrame = index
    }

    fun spriteAt(i: Int): Image {
        // Don't crash if there aren't enough frames (eg insufficient boost
        // frames on weapon or missing crew animations). Instead, fall back
        // to using the first frame.
        // This isn't especially nice, so add an assertion here that only
        // trips when -ea is specified on Java's command line. Mods ship such
        // weapons (MV: more boost levels than boost frames), so it only checks
        // vanilla content.
        assert(i in sprites.indices || xyz.znix.xftl.hs.HS.modded)
        return sprites.getOrElse(i) { sprites.first() }
    }

    override fun draw(x: Float, y: Float) {
        draw(x, y, Colour.white)
    }

    override fun draw(x: Float, y: Float, filter: Colour) {
        if (spec.blank) return
        currentFrame.draw(x, y, filter)
    }

    override fun draw(x: Float, y: Float, width: Float, height: Float) {
        if (spec.blank) return
        currentFrame.draw(x, y, width, height)
    }

    override fun draw(x: Float, y: Float, width: Float, height: Float, filter: Colour) {
        if (spec.blank) return
        currentFrame.draw(x, y, width, height, filter)
    }
}
