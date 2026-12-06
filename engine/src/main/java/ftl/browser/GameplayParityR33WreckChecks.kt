package ftl.browser

import xyz.znix.xftl.Ship
import xyz.znix.xftl.math.ConstPoint
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Round 33 (found by the ship sweep: the page stalled while a small Multiverse ship blew up): where a wreck's two or
 * three big blasts go.
 *
 * Ship::OnLoop (1.6.14 0x493f70) draws each blast `rand() % h` down and `rand() % (w - 128)` across ShipGraph::shipBox
 * and draws it again while it is under 64 px ((int)sqrt, 0x5a47a0) from the last one. A rooms' box without a point
 * that far from the last blast keeps the original in that loop for good, and ours spun there with it (Multiverse's
 * MU_LANIUS_SHUTTLE, 140 x 105 px of rooms: about one wreck in five). [Ship.wreckBlasts] is the original's loop
 * wherever that ends, and keeps the first draw where it does not.
 */
internal object GameplayParityR33WreckChecks {
    /** A fixed number stream; one asked for more than [cap] numbers has not come back. */
    private class Stream(seed: Int, private val cap: Int) {
        private var s = (seed * -0x61c88647) or 1
        var drawn = 0
        fun next(n: Int): Int {
            check(++drawn <= cap) { "no end after $cap numbers" }
            s = s xor (s shl 13); s = s xor (s ushr 17); s = s xor (s shl 5)
            return (s ushr 1) % n
        }
    }

    /** The original's loop as written: its blasts, and for a blast it would never place the first point it drew. */
    private class Original(val blasts: List<ConstPoint>, val stuckFirst: ConstPoint?)

    private fun far(a: ConstPoint, b: ConstPoint): Boolean {
        val dx = a.x - b.x; val dy = a.y - b.y
        return sqrt((dx * dx + dy * dy).toFloat()).toInt() >= 64
    }

    private fun original(x0: Int, y0: Int, w: Int, h: Int, st: Stream): Original {
        val rx = abs(w - 128).coerceAtLeast(1); val ry = h.coerceAtLeast(1)
        val out = ArrayList<ConstPoint>()
        var prev: ConstPoint? = null
        repeat(st.next(2) + 2) {
            var first: ConstPoint? = null
            var tries = 0
            var pos: ConstPoint
            while (true) {
                val y = st.next(ry); val x = st.next(rx)
                pos = ConstPoint(x0 + x, y0 + y)
                if (first == null) first = pos
                val p = prev
                if (p == null || far(pos, p)) break
                // after many near draws: is there a far point at all? (every point of the range, not the corners)
                if (++tries == 400) {
                    var any = false
                    for (yy in 0 until ry) for (xx in 0 until rx) if (far(ConstPoint(x0 + xx, y0 + yy), p)) any = true
                    if (!any) return Original(out, first)
                }
            }
            prev = pos; out += pos
        }
        return Original(out, null)
    }

    fun run(): String {
        var boxes = 0; var streams = 0; var same = 0; var kept = 0
        val keptBoxes = LinkedHashSet<String>()
        // every rooms' box of whole tiles up to 20 x 12, at an offset; 60 streams each
        for (tw in 1..20) for (th in 1..12) {
            val w = tw * 35; val h = th * 35; val x0 = 70; val y0 = 35
            val rx = abs(w - 128).coerceAtLeast(1); val ry = h
            boxes++
            for (seed in 1..60) {
                streams++
                val where = "box $w x $h, stream $seed"
                val ref = original(x0, y0, w, h, Stream(seed, 50_000_000))
                val ours = ArrayList<ConstPoint>()
                val st = Stream(seed, 2_000_000)
                try {
                    Ship.wreckBlasts(x0, y0, w, h, { st.next(it) }) { ours += it }
                } catch (e: IllegalStateException) {
                    throw IllegalStateException("the wreck's blasts never come ($where): ${e.message}; the original's loop ends here: ${ref.stuckFirst == null}")
                }
                check(ours.size in 2..3) { "${ours.size} blasts ($where)" }
                for (p in ours) check(p.x >= x0 && p.x < x0 + rx && p.y >= y0 && p.y < y0 + ry) { "a blast at ${p.x},${p.y} outside the drawn range ($where)" }
                if (ref.stuckFirst == null) {
                    check(ours == ref.blasts) { "blasts $ours, the original's loop gives ${ref.blasts} ($where)" }
                    same++
                } else {
                    val k = ref.blasts.size
                    check(ours.take(k) == ref.blasts) { "blasts ${ours.take(k)} before the one the original never places, the original's ${ref.blasts} ($where)" }
                    check(ours[k] == ref.stuckFirst) { "the blast the original never places is at ${ours[k]}, its first draw was ${ref.stuckFirst} ($where)" }
                    kept++; keptBoxes += "$w x $h"
                }
            }
        }
        // a box 128 px wide: the original divides by zero; ours draws one column
        val one = ArrayList<ConstPoint>()
        val st = Stream(7, 100_000)
        Ship.wreckBlasts(0, 0, 128, 350, { st.next(it) }) { one += it }
        check(one.size in 2..3 && one.all { it.x == 0 }) { "a 128 px wide box: $one" }
        check(kept > 0 && "140 x 105" in keptBoxes) { "no box where the original never returns among the tested ones ($keptBoxes)" }
        return "r33 wreck blasts: $boxes rooms' boxes x 60 streams = $streams wrecks: $same as the original's loop, $kept where it never " +
            "returns (first draw kept; boxes ${keptBoxes.joinToString(", ")})"
    }
}
