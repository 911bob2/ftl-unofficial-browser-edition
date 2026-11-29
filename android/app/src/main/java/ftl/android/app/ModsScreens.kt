package ftl.android.app

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import ftl.android.app.mods.ModLibrary
import ftl.android.app.ui.Badge
import ftl.android.app.ui.ButtonKind
import ftl.android.app.ui.Ftl
import ftl.android.app.ui.FtlButton
import ftl.android.app.ui.FtlDialog
import ftl.android.app.ui.Panel
import ftl.android.app.ui.Txt
import ftl.saves.CatalogueFile
import ftl.saves.Json
import ftl.saves.ModFile
import ftl.saves.arr
import ftl.saves.bool
import ftl.saves.long
import ftl.saves.objOrNull
import ftl.saves.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun mib(bytes: Long) = if (bytes < 104858) "%.0f KiB".format(maxOf(1.0, bytes / 1024.0)) else "%.1f MiB".format(bytes / 1048576.0)

/** A mod file as a save names it: its name and, when it has one, its version. */
fun modName(m: ModFile): String = m.name + (m.version.takeIf { it.isNotEmpty() }?.let { " $it" } ?: "")

/** New save's and a save's Mods dialog's line once Hyperspace.ftl was put first for the player (the "Hyperspace mod without Hyperspace" warning). */
const val HS_ADDED_FIRST = "Hyperspace.ftl is now first."

/** The badges of one mod file: Verified (in the website's catalogue) or Custom, and Hyperspace. */
@Composable
fun ModBadges(file: ModFile, hyperspace: Boolean = false) {
    Badge(if (file.verified) "Verified" else "Custom", if (file.verified) Ftl.success else Ftl.accent)
    if (hyperspace) Badge("Hyperspace", Ftl.info)
}

/** A mod file being added. It outlives the Mods screen: leaving it does not stop a download, and coming back shows how far it got. */
class ModWork {
    var busy by mutableStateOf(false)
    var status by mutableStateOf<String?>(null)
    var finished by mutableStateOf(0)
    var screenOpen = false
}

/**
 * The mod files on this device: add any local file (badged Verified or Custom), download the catalogue's files this
 * server offers or the official MEGA links, remove files. Mod files never leave the device; saves only name them.
 * The mod scripts' panel (their files, the mods allowed to run them) shows only once there is something in it.
 */
@Composable
fun ModsPanel(work: ModWork, scope: CoroutineScope, onClose: () -> Unit) {
    val app = FtlApplication.app
    val context = LocalContext.current
    val resolver = context.contentResolver
    BackHandler(onBack = onClose)
    DisposableEffect(work) {
        work.screenOpen = true
        onDispose { work.screenOpen = false }
    }
    var mods by remember(work.finished) { mutableStateOf(app.mods.list()) }
    val status = work.status
    val busy = work.busy
    var remove by remember { mutableStateOf<ModLibrary.Mod?>(null) }
    var offered by remember { mutableStateOf<List<CatalogueFile>>(emptyList()) }
    LaunchedEffect(Unit) {
        val api = app.account.api ?: return@LaunchedEffect
        offered = withContext(Dispatchers.IO) {
            runCatching {
                val o = api.request("GET", "/api/mods/catalogue").json.objOrNull()
                val ready = o?.get("files").arr().mapNotNull { f ->
                    val e = f.objOrNull() ?: return@mapNotNull null
                    if (e["server"].objOrNull()?.get("available").bool() == true) e["id"].str() else null
                }.toSet()
                app.mods.catalogue.filter { it.id in ready }
            }.getOrDefault(emptyList())
        }
    }
    fun run(label: String, task: ((Long, Long) -> Unit) -> ModLibrary.Mod) {
        work.busy = true
        work.status = label
        scope.launch {
            try {
                val mod = withContext(Dispatchers.IO) {
                    task { done, total -> work.status = if (total > 0) "$label ${done * 100 / total}%" else label }
                }
                work.status = "Added ${mod.label}."
            } catch (e: Exception) {
                work.status = e.message ?: "The mod file could not be added."
            } finally {
                work.busy = false
                work.finished++
                if (!work.screenOpen) Toast.makeText(context, work.status, Toast.LENGTH_LONG).show()
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) run("Checking the file…") { p -> app.mods.import(resolver, uri, p) }
    }

    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Txt("Mods", Ftl.h1, Modifier.weight(1f))
        FtlButton("Back", onClose, kind = ButtonKind.GHOST)
        FtlButton(if (busy) "Working…" else "Add file", { pick.launch(arrayOf("*/*")) }, kind = ButtonKind.PRIMARY, enabled = !busy, description = "Add a mod file, .ftl or .zip")
    }
    status?.let { Txt(it, Ftl.small.copy(color = if (busy) Ftl.muted else Ftl.ink)) }
    if (mods.isEmpty()) Txt("No mods yet. Add .ftl or .zip files.", Ftl.small)
    for (m in mods) Row(Modifier.fillMaxWidth().background(Ftl.surface).border(1.dp, Ftl.line).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Txt(m.heading, Ftl.h2)
                ModBadges(m.file, m.hyperspace)
            }
            Txt("${m.file.name} · ${mib(m.file.size)}", Ftl.small)
        }
        FtlButton("Remove", { remove = m }, kind = ButtonKind.DANGER, enabled = !busy, description = "Remove ${m.label}")
    }
    val missing = offered.filter { c -> mods.none { it.sha256 == c.sha256 } }
    val fromMega = app.mods.catalogue.filter { c -> c.id in app.mods.megaLinks && mods.none { it.sha256 == c.sha256 } }
    if (missing.isNotEmpty() || fromMega.isNotEmpty()) Panel(tab = "Download") {
        for (c in missing) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Txt("${c.title} ${c.version}", Ftl.body)
                Txt(mib(c.size), Ftl.small)
            }
            FtlButton("Download", { run("Downloading ${c.title}…") { p -> app.mods.download(app.account.api!!, c, p) } }, enabled = !busy, description = "Download ${c.title}")
        }
        for (c in fromMega) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Txt("${c.title} ${c.version}", Ftl.body)
                // Said where the player acts on it: this download goes to another company's servers.
                Txt("${mib(c.size)} · from mega.nz", Ftl.small)
            }
            FtlButton("Download", { run("Downloading ${c.title} from mega.nz…") { p ->
                app.mods.downloadMega(c, p) { work.status = "mega.nz asks this device for a proof of work (up to a few minutes)…" }
            } }, enabled = !busy, description = "Download ${c.title} from mega.nz")
        }
    }
    ModScripts(mods)

    remove?.let { m ->
        val used = app.store.list().count { s -> s.setup.mods.any { it.sha256 == m.sha256 } }
        FtlDialog("Remove ${m.label}?", { remove = null }, {
            FtlButton("Cancel", { remove = null })
            FtlButton("Remove", { app.mods.remove(m.sha256); mods = app.mods.list(); remove = null }, kind = ButtonKind.DANGER)
        }) {
            if (used > 0) Txt((if (used == 1) "1 save uses" else "$used saves use") + " this file and cannot be played here without it.")
        }
    }
}

/**
 * Chooses an ordered mod list from the device's files: tap to add or remove; files load in the order chosen
 * (Hyperspace first, then the mods built on it).
 */
@Composable
fun ModPicker(library: List<ModLibrary.Mod>, chosen: List<String>, onChange: (List<String>) -> Unit) {
    if (library.isEmpty()) {
        Txt("No mod files on this device. Add them under Mods.", Ftl.small)
        return
    }
    Txt("Tap in load order, Hyperspace first.", Ftl.small)
    for (m in library) {
        val at = chosen.indexOf(m.sha256)
        Row(Modifier.fillMaxWidth().defaultMinSize(minHeight = 48.dp).border(1.dp, if (at >= 0) Ftl.accent else Ftl.line)
            .toggleable(at >= 0, role = Role.Checkbox) { onChange(if (at >= 0) chosen - m.sha256 else chosen + m.sha256) }.padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt(if (at >= 0) "${at + 1}." else "–", Ftl.label, Modifier.width(24.dp))
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                Txt(m.heading, Ftl.body)
                ModBadges(m.file, m.hyperspace)
            }
        }
    }
    // A quiet hint while the chosen files use Hyperspace without Hyperspace.ftl (HyperspaceRule); starting asks once.
    val app = FtlApplication.app
    remember(library, chosen) { app.mods.withoutHyperspace(chosen) }?.let { m ->
        Txt("${m.label} needs Hyperspace.ftl, chosen first.", Ftl.small.copy(color = Ftl.accent))
    }
}

/**
 * Saves > a save > Advanced: change the mod files a save is locked to, with a warning. first: a file put first for the
 * player to confirm (Hyperspace.ftl, from the "Hyperspace mod without Hyperspace" warning); onChanged runs once the
 * change is made.
 */
@Composable
fun AdvancedDialog(id: String, first: String? = null, onChanged: () -> Unit = {}, onClose: () -> Unit) {
    val app = FtlApplication.app
    val save = remember { app.store.get(id) }
    val library = remember { app.mods.list() }
    if (save == null) {
        FtlDialog("Mods", onClose, { FtlButton("OK", onClose, kind = ButtonKind.PRIMARY) }) {
            Txt("Connect to the internet to download this save first.")
        }
        return
    }
    val have = library.map { it.sha256 }.toSet()
    // Files this device lacks stay in the list unless removed; they show as missing.
    var chosen by remember { mutableStateOf(save.setup.mods.map { it.sha256 }.let { m -> if (first != null && first in have) listOf(first) + (m - first) else m }) }
    val missing = save.setup.mods.filter { it.sha256 !in have }
    FtlDialog("Mods of ${save.name}", onClose, {
        FtlButton("Cancel", onClose)
        FtlButton("Change mods", {
            val files = chosen.map { sha -> library.firstOrNull { it.sha256 == sha }?.file ?: save.setup.mods.first { it.sha256 == sha } }
            app.store.update(id) { val setup = ftl.saves.Setup.of(files); it.copy(setup = setup, dirty = true, run = it.run?.let { run -> ftl.saves.Sync.runForSetup(run, setup.key) }) }
            app.sync.requestSync()
            onClose()
            onChanged()
        }, kind = ButtonKind.DANGER, enabled = chosen != save.setup.mods.map { it.sha256 })
    }) {
        if (first != null && first in have && first !in save.setup.mods.map { it.sha256 }) Txt(HS_ADDED_FIRST, Ftl.small.copy(color = Ftl.accent))
        Txt("Changing mods can break this run: content the new mods lack is removed when it loads. The save keeps its unlocks.", Ftl.small.copy(color = Ftl.error))
        for (m in missing) Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            val kept = m.sha256 in chosen
            Txt("Missing mod: ${modName(m)}", Ftl.small.copy(color = Ftl.error), Modifier.weight(1f))
            FtlButton(if (kept) "Remove" else "Keep", { chosen = if (kept) chosen - m.sha256 else chosen + m.sha256 }, description = (if (kept) "Remove " else "Keep ") + modName(m))
        }
        ModPicker(library, chosen) { chosen = it }
    }
}

/**
 * Mod scripts (sweep M1b, docs/HS_LUA.md): the private folder their io and os write to (this account, this device), with
 * Clear, and the mods allowed to run scripts that use files or programs, each with Ask again. Shown only when it holds something.
 */
@Composable
private fun ModScripts(mods: List<ModLibrary.Mod>) {
    val context = LocalContext.current
    var tick by remember { mutableStateOf(0) }
    val used = remember(tick) { ftl.android.app.mods.LuaSandbox.used(context) }
    val answers = remember(tick) { ftl.android.app.mods.LuaSandbox.answers(context) }
    var confirm by remember { mutableStateOf(false) }
    // Nothing written and nothing allowed: nothing to clear or to take back, so no panel.
    if (used > 0 || answers.isNotEmpty()) Panel(tab = "Mod scripts") {
        if (used > 0) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Txt("Files they wrote: " + mib(used), Ftl.body, Modifier.weight(1f))
            FtlButton("Clear", { confirm = true }, kind = ButtonKind.DANGER, description = "Clear the files mod scripts wrote")
        }
        for ((sha, answer) in answers) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            val name = mods.firstOrNull { it.sha256 == sha }?.label ?: "A removed mod (${sha.take(12)}…)"
            Column(Modifier.weight(1f)) {
                Txt(name, Ftl.body)
                Txt(if (answer == "real") "Allowed: real files and programs" else "Allowed: its private folder", Ftl.small.copy(color = if (answer == "real") Ftl.error else Ftl.muted))
            }
            FtlButton("Ask again", { ftl.android.app.mods.LuaSandbox.setAnswer(context, sha, null); tick++ }, kind = ButtonKind.GHOST, description = "Ask again for $name")
        }
    }
    if (confirm) FtlDialog("Clear mod script files?", { confirm = false }, {
        FtlButton("Cancel", { confirm = false })
        FtlButton("Clear", { ftl.android.app.mods.LuaSandbox.clear(context); confirm = false; tick++ }, kind = ButtonKind.DANGER)
    }) {
        Txt("Mods that keep settings or progress in files start over.")
    }
}
