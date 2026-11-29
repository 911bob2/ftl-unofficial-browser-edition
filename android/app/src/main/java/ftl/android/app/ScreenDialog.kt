package ftl.android.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import ftl.android.app.game.ScreenFit
import ftl.android.app.settings.SwitchRow
import ftl.android.app.ui.ButtonKind
import ftl.android.app.ui.ChoiceRow
import ftl.android.app.ui.Ftl
import ftl.android.app.ui.FtlButton
import ftl.android.app.ui.FtlDialog
import ftl.android.app.ui.Segmented
import ftl.android.app.ui.Txt

/**
 * This screen in landscape with the flight controls where [fit]'s layout puts them (HudLayout.preview with the groups'
 * usual sizes): the picture's borders in Original, the whole screen in Wide and Custom.
 */
@Composable
private fun LayoutPreview(fit: ScreenFit, screenW: Int, screenH: Int, places: String, modifier: Modifier = Modifier) {
    val canvasW = fit.canvasWidth(screenW, screenH)
    val (viewW, viewH) = fit.viewSize(screenW, screenH)
    val groups = xyz.znix.xftl.game.HudLayout.preview(true, canvasW, 768, xyz.znix.xftl.game.HudLayout.Mode.of(fit.layout.key),
        xyz.znix.xftl.game.HudLayout.parse(places))
    val described = when (fit.layout) {
        ScreenFit.Layout.ORIGINAL -> "The game in the middle of the screen with borders"
        ScreenFit.Layout.WIDE -> "The game on the whole screen, the controls at its edges"
        ScreenFit.Layout.CUSTOM -> "The game on the whole screen, the controls where you put them"
    }
    // No taller than a fifth of a phone held upright, so that on a wide or low screen the choices under it stay in sight.
    Canvas(modifier.heightIn(max = 150.dp).aspectRatio(screenW / screenH.toFloat()).semantics { contentDescription = described }) {
        drawRect(Color.Black)
        // the picture on the screen, then the canvas in it
        val pw = size.width * viewW / screenW
        val ph = size.height * viewH / screenH
        val px = (size.width - pw) / 2
        val py = (size.height - ph) / 2
        val u = minOf(pw / canvasW, ph / 768f)
        val ox = px + (pw - canvasW * u) / 2
        val oy = py + (ph - 768 * u) / 2
        drawRect(Color(0xFF2B2140), Offset(ox, oy), Size(canvasW * u, 768 * u))
        val enemy = groups[xyz.znix.xftl.game.HudLayout.Group.ENEMY]
        // the player's ship: in the middle of the room left between the crew list and the target box
        val crew = groups.getValue(xyz.znix.xftl.game.HudLayout.Group.CREW)
        val left = crew[0] + crew[2] + 20
        val right = (enemy?.get(0) ?: canvasW) - 20
        val shipW = minOf(380, right - left).coerceAtLeast(60)
        drawRoundRect(Color(0xFF8C979F), Offset(ox + ((left + right) / 2 - shipW / 2) * u, oy + 250 * u), Size(shipW * u, 230 * u),
            androidx.compose.ui.geometry.CornerRadius(30 * u))
        for ((g, r) in groups) {
            val topLeft = Offset(ox + r[0] * u, oy + r[1] * u)
            val sz = Size(r[2] * u, r[3] * u)
            if (g == xyz.znix.xftl.game.HudLayout.Group.ENEMY) {
                drawRect(Color(0x33E6EEEA), topLeft, sz)
                drawRect(Color(0xFFE6EEEA), topLeft, sz, style = Stroke(1.5f))
            } else {
                drawRect(Color(0xCC91E76C), topLeft, sz)
            }
        }
    }
}

/**
 * Settings > Screen: how the game fills this device's screen and where the flight controls go (ScreenFit, docs/ANDROID.md),
 * as one list under a picture of the choice: Original (the game's own picture with borders), Wide and Custom (the whole
 * screen, HudLayout), and the two older ways to fill the screen with the original layout, Stretched and Other shape.
 * Custom adds its arranger's switch; a tall enough screen adds the sharper picture's switch.
 */
@Composable
fun ScreenDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    var fit by remember { mutableStateOf(ScreenFit.load(context)) }
    // Custom's places are kept per mod setup (SetupPlaces): this shows those of the setup played last
    val setup = remember { ScreenFit.lastSetup(context) }
    var places by remember { mutableStateOf(setup?.let { ScreenFit.places(context, it.first) } ?: ScreenFit.setupPlaces(context).legacy() ?: "") }
    var arrange by remember { mutableStateOf(ScreenFit.arrangeRequested(context)) }
    val screen = remember { ScreenFit.screenSize(context) }
    val ratios = remember { ScreenFit.customRatios(screen.first, screen.second) }
    val original = ScreenFit.original(screen.first, screen.second)
    val shapeMatches = kotlin.math.abs(screen.first / screen.second.toDouble() / original.value - 1) < 0.01
    val narrow = screen.first / screen.second.toDouble() < ScreenFit.ORIGINALS.last().value * 0.99
    fun choose(next: ScreenFit) {
        fit = next
        next.save(context)
    }
    val plain = fit.layout == ScreenFit.Layout.ORIGINAL
    FtlDialog("Screen", onClose, { FtlButton("Done", onClose, kind = ButtonKind.PRIMARY) }) {
        LayoutPreview(fit, screen.first, screen.second, places, Modifier.align(Alignment.CenterHorizontally))
        Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChoiceRow("Original", plain && fit.mode == ScreenFit.Mode.DEFAULT, if (shapeMatches) "As in the game" else "${original.label} with borders") {
                choose(fit.copy(layout = ScreenFit.Layout.ORIGINAL, mode = ScreenFit.Mode.DEFAULT))
            }
            ChoiceRow("Wide", fit.layout == ScreenFit.Layout.WIDE, if (narrow) "Controls at the edges, borders above and below" else "Whole screen, controls at the edges") {
                choose(fit.copy(layout = ScreenFit.Layout.WIDE))
            }
            ChoiceRow("Custom", fit.layout == ScreenFit.Layout.CUSTOM, "Whole screen, controls where you put them") { choose(fit.copy(layout = ScreenFit.Layout.CUSTOM)) }
            ChoiceRow("Stretched", plain && fit.mode == ScreenFit.Mode.STRETCH, "Original, pulled to the whole screen") {
                choose(fit.copy(layout = ScreenFit.Layout.ORIGINAL, mode = ScreenFit.Mode.STRETCH))
            }
            ChoiceRow("Other shape", plain && fit.mode == ScreenFit.Mode.CUSTOM, "Experimental: mod screens can look wrong") {
                choose(fit.copy(layout = ScreenFit.Layout.ORIGINAL, mode = ScreenFit.Mode.CUSTOM, ratio = fit.ratio?.takeIf { it in ratios } ?: ratios.last()))
            }
        }
        if (plain && fit.mode == ScreenFit.Mode.CUSTOM) {
            val shown = (ratios + listOfNotNull(fit.ratio)).distinct()
            Segmented(shown.map { it.label }, shown.indexOf(fit.ratio).takeIf { it >= 0 }, name = "Shape") { choose(fit.copy(ratio = shown[it])) }
        }
        if (fit.layout == ScreenFit.Layout.CUSTOM) {
            SwitchRow("Arrange in the next game", "Opens on the ship screen", arrange, framed = true) { on ->
                ScreenFit.requestArrange(context, on)
                arrange = on
            }
            // each mod setup has its own controls (Hyperspace and the mods add some): its own arrangement
            if (setup != null) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Txt("Shown: ${setup.second}. Each mod setup has its own.", Ftl.small, Modifier.weight(1f))
                if (places.isNotEmpty()) FtlButton("Reset", {
                    ScreenFit.savePlaces(context, setup.first, "")
                    places = ""
                }, kind = ButtonKind.GHOST, description = "Reset the arrangement to Wide")
            }
        }
        if (screen.second >= ScreenFit.SHARP_FROM) SwitchRow("Sharp picture", "Turn off if the game runs slowly", fit.sharp, framed = true) { choose(fit.copy(sharp = it)) }
    }
}
