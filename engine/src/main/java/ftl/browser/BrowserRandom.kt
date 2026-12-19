package ftl.browser
import kotlin.random.Random

/** Stable 48-bit LCG: persistent simulation RNG, separate from decorative draws. */
object BrowserRandom : Random() {
    private const val MASK = (1L shl 48) - 1
    private var state = (System.nanoTime() xor 0x5DEECE66DL) and MASK
    /** Diagnostics only (compared with recorded 1.6.14 runs): draw from [NativeRandom], so the draw order matches the original's. */
    @JvmField var nativeStream = false
    override fun nextBits(bitCount: Int): Int {
        if (bitCount == 0) return 0
        if (nativeStream) return NativeRandom.nextBits(bitCount)
        state = (state * 0x5DEECE66DL + 11) and MASK
        return (state ushr (48 - bitCount)).toInt()
    }
    @JvmStatic fun snapshot(): String = state.toString()
    @JvmStatic fun restore(value: String?) { if (value != null) state = value.toLong() and MASK }

    /**
     * The original's `random32() % n` (one draw for every n, one included). Kotlin's `nextInt(n)` and `random()`
     * draw nothing for n = 1 and take the top bits for a power of two, so a pick the original makes this way goes
     * through here.
     */
    @JvmStatic fun below(n: Int): Int {
        require(n > 0) { "below($n)" }
        return nextBits(31) % n
    }

    /** `list[random32() % size]`: one draw, also for a list of one. */
    @JvmStatic fun <T> pick(list: List<T>): T = list[below(list.size)]
}
