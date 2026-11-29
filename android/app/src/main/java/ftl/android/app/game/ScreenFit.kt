package ftl.android.app.game

import android.content.Context
import android.graphics.Point
import android.view.WindowManager
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * How the game's picture fills the screen. The device's setting, kept apart from saves and settings.xml, so it never
 * reaches a save or a mod hash.
 *
 * - [Mode.DEFAULT]: the game's own shape with borders. The game has two: 16:9 (its art and its desktop layout) and 4:3
 *   (its iPad layout). The one giving this screen the larger picture is used.
 * - [Mode.STRETCH]: that same picture pulled to the whole screen, unevenly.
 * - [Mode.CUSTOM]: a canvas of the chosen shape, in even scale with borders if it differs from the screen. The HUD stays
 *   a centred 1024 wide block and the scene covers the rest.
 *
 * The game's view is sized to the picture ([viewSize]), so the borders are not part of it and fingers on them reach
 * nothing. Only [Mode.STRETCH] has a view whose shape differs from the canvas; GameRenderer maps x and y apart for it.
 *
 * [sharp]: the frame is drawn at twice the canvas's pixels and scaled down to the screen, instead of drawn at the canvas's
 * pixels and scaled up. The game's nearest-filtered art keeps hard edges that way. Layout and touch do not change.
 *
 * [layout]: where the flight controls go (HudLayout, docs/HUD_LAYOUT.md). [Layout.ORIGINAL] keeps everything above. Wide
 * and Custom take the whole screen whatever [mode] says (a screen narrower than 4:3 keeps 4:3 with borders above and
 * below: the touch layout is 768 high): the controls stand at its edges (Wide) or where the player put them (Custom).
 */
data class ScreenFit(val mode: Mode = Mode.DEFAULT, val ratio: Ratio? = null, val sharp: Boolean = true, val layout: Layout = Layout.ORIGINAL) {
    enum class Mode { DEFAULT, STRETCH, CUSTOM }

    /** Settings > Screen's layout of the flight controls; [key] is HudLayout's. */
    enum class Layout(val key: String) { ORIGINAL("original"), WIDE("wide"), CUSTOM("custom") }

    /** A screen shape, width to height, written "19.5:9". */
    data class Ratio(val label: String) {
        val value: Double = label.split(":").let { it[0].toDouble() / it[1].toDouble() }
    }

    /** The picture's width over height on a screen of this size. */
    fun shape(screenW: Int, screenH: Int): Double = when {
        layout != Layout.ORIGINAL -> wholeScreen(screenW, screenH)
        mode == Mode.CUSTOM -> ratio?.value?.coerceAtLeast(ORIGINALS.last().value) ?: original(screenW, screenH).value
        else -> original(screenW, screenH).value
    }

    /** The width of the canvas the touch layout draws on; its height is always 768. */
    fun canvasWidth(screenW: Int, screenH: Int): Int =
        (CANVAS_H * shape(screenW, screenH)).roundToInt().coerceAtLeast(MIN_CANVAS_W)

    /** The game view's size, width then height, centred on a screen of this size. */
    fun viewSize(screenW: Int, screenH: Int): Pair<Int, Int> {
        if ((mode == Mode.STRETCH && layout == Layout.ORIGINAL) || screenW <= 0 || screenH <= 0) return screenW to screenH
        val r = shape(screenW, screenH)
        return if (screenW / screenH.toDouble() > r) (screenH * r).roundToInt() to screenH
        else screenW to (screenW / r).roundToInt()
    }

    /** Pixels drawn per canvas unit on a screen this tall: doubling only helps where the frame is scaled up. */
    fun renderScale(screenH: Int): Int = if (sharp && screenH >= SHARP_FROM) 2 else 1

    /** Stretch pulls the picture only in the Original layout. */
    val stretched: Boolean get() = mode == Mode.STRETCH && layout == Layout.ORIGINAL

    fun save(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString("mode", mode.name).putString("ratio", ratio?.label).putBoolean("sharp", sharp).putString("layout", layout.key).apply()
    }

    companion object {
        private const val PREFS = "screen"
        private const val CANVAS_H = 768
        private const val MIN_CANVAS_W = 1024
        const val SHARP_FROM = 900

        /** Below this shape a screen counts as a tablet's. */
        private const val PHONE_FROM = 1.7

        /** The game's own shapes, widest first. */
        val ORIGINALS = listOf(Ratio("16:9"), Ratio("4:3"))
        val PHONE_RATIOS = listOf("16:9", "18:9", "19.5:9", "20:9", "21:9").map(::Ratio)
        val TABLET_RATIOS = listOf("4:3", "3:2", "16:10").map(::Ratio)

        fun original(screenW: Int, screenH: Int): Ratio = ORIGINALS.maxBy { r ->
            min(screenW.toDouble(), screenH * r.value) * min(screenH.toDouble(), screenW / r.value)
        }

        /**
         * The shapes worth offering on a landscape screen of this size: those of its kind (phone or tablet) that fit it.
         * A shape wider than the screen only shrinks the picture. The screen's own shape is added when none matches it.
         */
        fun customRatios(screenW: Int, screenH: Int): List<Ratio> {
            val screen = max(screenW, screenH) / min(screenW, screenH).coerceAtLeast(1).toDouble()
            val fits = (if (screen >= PHONE_FROM) PHONE_RATIOS else TABLET_RATIOS).filter { it.value <= screen * 1.01 }
            val own = Ratio(String.format(Locale.ROOT, "%.2f:9", screen * 9))
            return when {
                screen < ORIGINALS.last().value -> listOf(ORIGINALS.last())
                fits.any { it.value >= screen * 0.99 } -> fits
                else -> fits + own
            }
        }

        fun load(context: Context): ScreenFit {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val mode = Mode.entries.firstOrNull { it.name == prefs.getString("mode", null) } ?: Mode.DEFAULT
            val ratio = runCatching { prefs.getString("ratio", null)?.let(::Ratio) }.getOrNull()
            val sharp = prefs.getBoolean("sharp", true)
            val layout = Layout.entries.firstOrNull { it.key == prefs.getString("layout", null) } ?: Layout.ORIGINAL
            return if (mode == Mode.CUSTOM && ratio == null) ScreenFit(sharp = sharp, layout = layout) else ScreenFit(mode, ratio, sharp, layout)
        }

        /** Wide and Custom: the screen's own shape, kept between 4:3 (the touch layout's narrowest) and [WIDEST]. */
        fun wholeScreen(screenW: Int, screenH: Int): Double {
            if (screenW <= 0 || screenH <= 0) return ORIGINALS.first().value
            return (max(screenW, screenH) / min(screenW, screenH).toDouble()).coerceIn(ORIGINALS.last().value, WIDEST)
        }

        /** The widest canvas, 1920 x 768 (no phone is wider than 2.5:1; GameRenderer's largest frame). */
        const val WIDEST = 2.5

        /** Custom's places (HudLayout.serialize) per mod setup, kept with the screen setting ([SetupPlaces]). */
        fun setupPlaces(context: Context): SetupPlaces {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return SetupPlaces(object : SetupPlaces.Store {
                override fun get(key: String): String? = prefs.getString(key, null)
                override fun put(key: String, value: String) { prefs.edit().putString(key, value).apply() }
                override fun remove(key: String) { prefs.edit().remove(key).apply() }
            })
        }

        /** [setup]'s places (ftl.saves.Setup.key). */
        fun places(context: Context, setup: String): String = setupPlaces(context).places(setup)

        fun savePlaces(context: Context, setup: String, places: String) = setupPlaces(context).save(setup, places)

        /** The setup of the last game started and its name, for Settings > Screen (which arrangement it shows). */
        fun lastSetup(context: Context): Pair<String, String>? {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val key = prefs.getString("lastSetup", null) ?: return null
            return key to (prefs.getString("lastSetupName", null) ?: key)
        }

        fun noteSetup(context: Context, key: String, name: String) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("lastSetup", key).putString("lastSetupName", name).apply()
        }

        /** Settings > Screen's "Arrange in the next game": the next game opens the arranger when it reaches the ship screen. */
        fun requestArrange(context: Context, on: Boolean = true) {
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("arrange", on).apply()
        }

        fun arrangeRequested(context: Context): Boolean = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("arrange", false)

        /** The whole display in landscape, bars and cutouts included: the game hides the bars and draws beside the cutout. */
        @Suppress("DEPRECATION")
        fun screenSize(context: Context): Pair<Int, Int> {
            val p = Point()
            context.getSystemService(WindowManager::class.java).defaultDisplay.getRealSize(p)
            return max(p.x, p.y) to min(p.x, p.y)
        }
    }
}
