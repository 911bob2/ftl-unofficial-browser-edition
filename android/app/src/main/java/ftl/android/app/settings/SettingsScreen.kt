package ftl.android.app.settings

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import ftl.android.app.FtlApplication
import ftl.android.app.ScreenDialog
import ftl.android.app.SignOut
import ftl.android.app.sync.Account
import ftl.android.app.game.Magnifier
import ftl.android.app.game.ScreenFit
import ftl.android.app.game.Zoom
import ftl.android.app.icons.AppIcon
import ftl.android.app.icons.AppIcons
import ftl.android.app.log.DebugLog
import ftl.android.app.ui.ButtonKind
import ftl.android.app.ui.ChoiceRow
import ftl.android.app.ui.Ftl
import ftl.android.app.ui.FtlButton
import ftl.android.app.ui.FtlDialog
import ftl.android.app.ui.FtlSwitch
import ftl.android.app.ui.OptionRow
import ftl.android.app.ui.Panel
import ftl.android.app.ui.Segmented
import ftl.android.app.ui.Tick
import ftl.android.app.ui.Txt
import ftl.android.app.ui.clock
import ftl.android.app.update.UpdateCheck
import ftl.android.app.update.Updates
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A row that turns something on or off, the whole row being the target; dimmed while it has no effect ([active]); [framed]:
 * in a frame like the option rows beside it. [text]: a few words under the name, only where the name does not say it.
 */
@Composable
internal fun SwitchRow(title: String, text: String?, on: Boolean, active: Boolean = true, framed: Boolean = false, onChange: (Boolean) -> Unit) {
    val frame = if (framed) Modifier.border(1.dp, Ftl.line) else Modifier
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).then(frame).toggleable(on, role = Role.Switch, onValueChange = onChange)
        .then(if (framed) Modifier.padding(horizontal = 12.dp, vertical = 10.dp) else Modifier).alpha(if (active) 1f else 0.45f),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt(title, Ftl.label)
            if (text != null) Txt(text, Ftl.small)
        }
        FtlSwitch(on)
    }
}

/**
 * The launcher's settings, over the screen they were opened from: one page, each choice a switch or a row that opens its
 * own dialog. They belong to this device, not to a save. Game is what a player sets for play; App is the icon and the
 * updates; Account (signed in only) has Sign out, the one place it is; Advanced, closed until it is asked for or
 * something in it is on, holds what is for problems, testing and trusted mods: the debug log, the debug console and the
 * Lua sandbox. A save's export is in its own ⋯ menu and import is on the saves list.
 */
@Composable
fun SettingsPage(user: Account.User?, onSignOut: () -> Unit, onClose: () -> Unit) {
    BackHandler(onBack = onClose)
    val page = Modifier.widthIn(max = 820.dp).fillMaxWidth()
    // The empty pointer input takes every touch, so that none reaches the screen lying underneath.
    Column(Modifier.fillMaxSize().pointerInput(Unit) {}) {
        // Outside the scrolling part, so that the way back is always on screen.
        Box(Modifier.fillMaxWidth().padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 4.dp), contentAlignment = Alignment.TopCenter) {
            Row(page, verticalAlignment = Alignment.CenterVertically) {
                Txt("Settings", Ftl.h1, Modifier.weight(1f))
                FtlButton("Back", onClose, kind = ButtonKind.GHOST)
            }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 18.dp), contentAlignment = Alignment.TopCenter) {
            val twoColumns = maxWidth >= 680.dp
            if (twoColumns) Row(page, horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) { GameSection() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                    AppSection()
                    if (user != null) AccountSection(user, onSignOut)
                    AdvancedSection()
                }
            } else Column(page, verticalArrangement = Arrangement.spacedBy(18.dp)) {
                GameSection()
                AppSection()
                if (user != null) AccountSection(user, onSignOut)
                AdvancedSection()
            }
        }
    }
}

/** Who is signed in and where, with Sign out (it asks first: SignOut). */
@Composable
private fun AccountSection(user: Account.User, onSignOut: () -> Unit) {
    Panel(tab = "Account") {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Txt(user.username, Ftl.label)
                Txt(user.server.substringAfter("://"), Ftl.small)
            }
            FtlButton(SignOut.YES, onSignOut)
        }
    }
}

/** What Settings > Screen is set to: the layout's name, and Standard where the sharper picture was turned off. */
internal fun screenValue(fit: ScreenFit, sharpOffered: Boolean): String {
    val layout = when {
        fit.layout == ScreenFit.Layout.WIDE -> "Wide"
        fit.layout == ScreenFit.Layout.CUSTOM -> "Custom"
        fit.mode == ScreenFit.Mode.DEFAULT -> "Original"
        fit.mode == ScreenFit.Mode.STRETCH -> "Stretched"
        else -> "Other shape ${fit.ratio?.label ?: ""}".trim()
    }
    return if (sharpOffered && !fit.sharp) "$layout · Standard resolution" else layout
}

@Composable
private fun GameSection() {
    val context = LocalContext.current
    val app = FtlApplication.app
    var dialog by remember { mutableStateOf<String?>(null) }
    var fit by remember { mutableStateOf(ScreenFit.load(context)) }
    var language by remember { mutableStateOf(GameLanguage.read(app.store.settings())) }
    var haptics by remember { mutableStateOf(hapticsValue(context)) }
    var magnifier by remember { mutableStateOf(Magnifier.enabled(context)) }
    var zoomOn by remember { mutableStateOf(Zoom.enabled(context)) }
    var zoom by remember { mutableStateOf(Zoom.load(context)) }
    Panel(tab = "Game") {
        OptionRow("Screen", screenValue(fit, ScreenFit.screenSize(context).second >= ScreenFit.SHARP_FROM), { dialog = "screen" })
        OptionRow("Language", GameLanguage.label(language), { dialog = "language" })
        OptionRow("Haptics", haptics, { dialog = "haptics" })
        SwitchRow("Magnifier", "Enlarges what is under a held finger", magnifier, framed = true) { on ->
            Magnifier.setEnabled(context, on)
            magnifier = on
        }
        SwitchRow("Pinch to zoom", "A two-finger tap goes back to 1x", zoomOn, framed = true) { on ->
            Zoom.setEnabled(context, on)
            zoomOn = on
        }
        if (zoomOn) OptionRow("Minimap", Zoom.describe(zoom), { dialog = "minimap" })
    }
    when (dialog) {
        "screen" -> ScreenDialog { dialog = null; fit = ScreenFit.load(context) }
        "haptics" -> HapticsDialog { dialog = null; haptics = hapticsValue(context) }
        "minimap" -> MinimapDialog(zoom, { s -> Zoom.save(context, s); zoom = s }) { dialog = null }
        "language" -> FtlDialog("Language", { dialog = null }, { FtlButton("Cancel", { dialog = null }) }) {
            val shown = GameLanguage.CHOICES + listOfNotNull(language?.takeIf { code -> code != "en" && GameLanguage.CHOICES.none { it.first == code } }?.let { it to it })
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((code, name) in shown) ChoiceRow(name, language == code || code == "" && language == "en") {
                    app.store.putSettings(GameLanguage.write(app.store.settings(), code))
                    language = code
                    dialog = null
                }
            }
        }
    }
}

/** Settings > Minimap (with Pinch to zoom on): shown or not, its size, and back to its first place. It is dragged by its bar in the game. */
@Composable
private fun MinimapDialog(s: Zoom.Settings, onChange: (Zoom.Settings) -> Unit, onClose: () -> Unit) {
    FtlDialog("Minimap", onClose, { FtlButton("Done", onClose, kind = ButtonKind.PRIMARY) }) {
        SwitchRow("Show while zoomed", null, s.minimap) { onChange(s.copy(minimap = it)) }
        Txt("Size", Ftl.label)
        Segmented(Zoom.Size.entries.map { it.label }, s.size.ordinal, name = "Size") { onChange(s.copy(size = Zoom.Size.entries[it])) }
        val home = s.placeX == Zoom.DEFAULT_X && s.placeY == Zoom.DEFAULT_Y
        FtlButton("Move back to the top right", { onChange(s.copy(placeX = Zoom.DEFAULT_X, placeY = Zoom.DEFAULT_Y)) }, enabled = !home)
    }
}

/** The icon, the Random choice and what a change may have to ask. Changes go one at a time, off the main thread; the screen moves at once. */
private class IconState(val icons: AppIcons) {
    var supported by mutableStateOf(icons.supported)
    var current by mutableStateOf(icons.current)
    var random by mutableStateOf(icons.random)
    var changedTo by mutableStateOf<AppIcon?>(null)
    var warning by mutableStateOf<(() -> Unit)?>(null)
    var refused by mutableStateOf(false)
}

@Composable
private fun IconDialog(state: IconState, scope: CoroutineScope, onClose: () -> Unit) {
    val icons = state.icons

    fun apply(icon: AppIcon?, wantRandom: Boolean) {
        val act = {
            state.random = wantRandom
            state.changedTo = icon
            if (icon != null) state.current = icon
            scope.launch {
                val ok = withContext(Dispatchers.IO) {
                    synchronized(icons) {
                        icons.random = wantRandom
                        icon == null || icons.set(icon)
                    }
                }
                if (!ok) {
                    state.refused = true
                    state.current = icons.current
                    state.random = false
                    state.supported = icons.supported
                }
            }
        }
        // Where a home screen app has not been seen to keep its icon through a change, the player says yes first, once.
        if (icons.homeTested || icons.warned) act() else state.warning = { icons.warned = true; act() }
    }

    // One row where the screen is wide enough, so that landscape needs no scrolling; three rows of three otherwise.
    FtlDialog("App icon", onClose, { FtlButton("Done", onClose, kind = ButtonKind.PRIMARY) }, wide = true) {
        SwitchRow("Random", "A new icon each time you leave the app", state.random) { apply(null, it) }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            // A tile needs room for its longest label, whole, at the player's font size.
            val tile = 66.dp * LocalDensity.current.fontScale
            val columns = listOf(icons.all.size, 3).firstOrNull { (maxWidth - 8.dp * (it - 1)) / it >= tile } ?: 2
            Column(Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in icons.all.chunked(columns)) Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    for (icon in row) IconTile(icon.title, state.current == icon, Modifier.weight(1f).fillMaxHeight(), { apply(icon, false) }) { IconImage(icon, 56) }
                }
            }
        }
        // Said only after a change: the home screen takes a moment, which would otherwise look like nothing happened.
        if (state.changedTo != null) Txt("Your home screen shows it within a few seconds.", Ftl.small)
    }
}

/** Kept out of the chooser so that a refusal, which takes the chooser away, can still say so. */
@Composable
private fun IconQuestions(state: IconState) {
    state.warning?.let { go ->
        FtlDialog("Your home screen may lose the icon", { state.warning = null }, {
            FtlButton("Cancel", { state.warning = null })
            FtlButton("Continue", { state.warning = null; go() }, kind = ButtonKind.PRIMARY)
        }) {
            Txt("Some home screen apps remove the icon you placed when an app changes its icon. If yours does, add it again from the app list.")
        }
    }
    if (state.refused) FtlDialog("Icon not changed", { state.refused = false }, { FtlButton("OK", { state.refused = false }, kind = ButtonKind.PRIMARY) }) {
        Txt("This device does not let apps change their icon.")
    }
}

@Composable
private fun IconTile(label: String, chosen: Boolean, modifier: Modifier, onClick: () -> Unit, image: @Composable () -> Unit) {
    Box(modifier.border(if (chosen) 2.dp else 1.dp, if (chosen) Ftl.accent else Ftl.line).selectable(chosen, role = Role.RadioButton, onClick = onClick)) {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp, horizontal = 4.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            image()
            Txt(label, Ftl.small.copy(fontSize = 12.sp, lineHeight = 15.sp, textAlign = TextAlign.Center, color = if (chosen) Ftl.accent else Ftl.ink), Modifier.fillMaxWidth())
        }
        if (chosen) Tick(Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun IconImage(icon: AppIcon, sizeDp: Int) {
    val resources = LocalResources.current
    val px = with(LocalDensity.current) { sizeDp.dp.roundToPx() }
    var bitmap by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(icon) {
        bitmap = withContext(Dispatchers.Default) { resources.getDrawable(icon.image, null)?.toBitmap(px, px)?.asImageBitmap() }
    }
    val shown = bitmap
    if (shown != null) Image(shown, null, Modifier.size(sizeDp.dp)) else Spacer(Modifier.size(sizeDp.dp))
}

/**
 * The app itself: its icon, Check for updates (now, whatever the switch) and the automatic check's switch
 * (docs/ANDROID.md, "Updates"). The row names this version, so the page has no other version line.
 */
@Composable
private fun AppSection() {
    val context = LocalContext.current
    val updates = FtlApplication.app.updates
    // Not the icon chooser's: closing it right after a tap must not lose the answer.
    val scope = rememberCoroutineScope()
    val icons = remember { IconState(AppIcons(context)) }
    var choosingIcon by remember { mutableStateOf(false) }
    var auto by remember { mutableStateOf(updates.auto) }
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateCheck.Result?>(null) }
    Panel(tab = "App") {
        if (icons.supported) OptionRow("App icon", if (icons.random) "Random" else icons.current.title, { choosingIcon = true }) { IconImage(icons.current, 36) }
        val mine = updates.current
        OptionRow("Check for updates", when (val r = result) {
            null -> if (checking) "Checking…" else "Version $mine"
            UpdateCheck.Result.UpToDate -> "Version $mine is the latest"
            is UpdateCheck.Result.Available -> "Version ${r.release.version} is available"
            is UpdateCheck.Result.Failed -> r.reason
        }, {
            if (!checking) {
                checking = true
                result = null
                scope.launch {
                    result = withContext(Dispatchers.IO) { updates.checkNow() }
                    checking = false
                }
            }
        })
        (result as? UpdateCheck.Result.Available)?.let { a -> FtlButton("Download", { Updates.open(context, a.release) }, kind = ButtonKind.PRIMARY) }
        SwitchRow("Check automatically", "Asks GitHub once a day", auto, framed = true) { on -> updates.auto = on; auto = on }
    }
    if (choosingIcon && icons.supported) IconDialog(icons, scope) { choosingIcon = false }
    IconQuestions(icons)
}

/**
 * What a player seldom needs and what can do harm, one level down: the debug log with its export (docs/ANDROID.md, "Debug
 * log"), the debug console (docs/CONSOLE.md) and "Disable Lua sandboxing (dangerous)" (sweep M1b, docs/HS_LUA.md: off by
 * default, per device; on, mods the player lets run get real files in this app's storage and /system/bin/sh; turning it on
 * asks with the dangers, turning it off asks nothing). Closed at first; open when one of the three is on, so that what is
 * switched on is in sight.
 */
@Composable
private fun AdvancedSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var enabled by remember { mutableStateOf(DebugLog.enabled) }
    var console by remember { mutableStateOf(ftl.android.app.game.ConsoleButton.enabled(context)) }
    var unsandboxed by remember { mutableStateOf(ftl.android.app.mods.LuaSandbox.unsandboxed(context)) }
    var open by rememberSaveable { mutableStateOf(enabled || console || unsandboxed) }
    var confirm by remember { mutableStateOf(false) }
    var tick by remember { mutableIntStateOf(0) }
    var exporting by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<String?>(null) }
    val bytes = remember(tick, enabled) { DebugLog.bytes }
    val lastProblem = remember(tick) { DebugLog.lastProblem }
    // The size goes on growing while the log is on.
    LaunchedEffect(enabled) {
        while (enabled) {
            delay(2000)
            tick++
        }
    }
    val create = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri: Uri? ->
        if (uri != null) {
            exporting = true
            problem = null
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        val out = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("no stream")
                        out.use { DebugLog.export(context, it) }
                    }
                    Toast.makeText(context, "Log saved.", Toast.LENGTH_LONG).show()
                } catch (e: Exception) {
                    runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }
                    android.util.Log.w("FTL", "Log export failed", e)
                    problem = "The log could not be written there."
                } finally {
                    exporting = false
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).border(1.dp, Ftl.line)
        .clickable(role = Role.Button, onClickLabel = if (open) "Close" else "Open") { open = !open }.padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Txt("Advanced", Ftl.label)
            Txt("Debug log, debug console, Lua sandbox", Ftl.small)
        }
        Txt(if (open) "▾" else "▸", Ftl.h2.copy(color = Ftl.secondary), Modifier.clearAndSetSemantics {})
    }
    if (open) Panel {
        SwitchRow("Debug log", "For reporting a problem", enabled) { enabled = it; DebugLog.enabled = it; tick++ }
        // What there is to send, and what is in it: shown once there is a log or a crash report to export.
        if (enabled || bytes > 0) {
            Txt(listOfNotNull(if (bytes == 0L) "Nothing recorded yet" else "Recorded: " + if (bytes < 1024) "$bytes bytes" else "${bytes / 1024} KB", lastProblem?.let { "last problem ${clock(it)}" }).joinToString(" · "),
                Ftl.small.copy(color = if (lastProblem != null) Ftl.accent else Ftl.muted))
            Txt("It holds what the app and game did and this device's model and Android version; passwords and email addresses are removed.", Ftl.small)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FtlButton(if (exporting) "Exporting…" else "Export log", { create.launch("ftl-debug-log-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmm")) + ".txt") }, enabled = !exporting)
                FtlButton("Clear", { DebugLog.clear(); tick++ }, kind = ButtonKind.GHOST, enabled = bytes > 0, description = "Clear the log")
            }
        }
        problem?.let { Txt(it, Ftl.small.copy(color = Ftl.error)) }
        // docs/CONSOLE.md: the debug console and its floating >_ button, from the next game started
        SwitchRow("Debug console", "Its cheat commands can change your profile for good", console) { console = it; ftl.android.app.game.ConsoleButton.setEnabled(context, it) }
        SwitchRow("Disable Lua sandboxing (dangerous)", "Lets mods you allow use this app's files and run programs", unsandboxed) { want ->
            if (want) confirm = true else { ftl.android.app.mods.LuaSandbox.setUnsandboxed(context, false); unsandboxed = false }
        }
    }
    if (confirm) FtlDialog("Disable Lua sandboxing?", { confirm = false }, {
        FtlButton("Cancel", { confirm = false }, kind = ButtonKind.GHOST)
        FtlButton("Disable sandboxing", { ftl.android.app.mods.LuaSandbox.setUnsandboxed(context, true); unsandboxed = true; confirm = false }, kind = ButtonKind.DANGER)
    }) {
        Txt("Only for mods you trust. A mod could delete your saves, read your account sign-in and send it anywhere.")
        Txt("Scripts of the mods you allow read and write this app's own files and run programs on this device as this app (/system/bin/sh), which can reach the network. The game asks about each such mod when it starts; the others stay sandboxed.", Ftl.small)
    }
}
