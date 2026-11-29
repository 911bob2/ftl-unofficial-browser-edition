package ftl.android.app

import ftl.saves.Summary
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.Instant

/**
 * The save questions use the website's words (web/save-words.mjs), and the save list's line the website's rules
 * (web/saves-ui.mjs summaryLine, shipLabel). The website's dialogs are checked by tests/saves-browser.mjs, the launcher's
 * on the emulator (docs/ANDROID.md).
 */
class SaveWordsTest {
    private fun web(name: String) = File("../../web/$name").readText()

    @Test
    fun everyQuestionHasTheWebsitesWords() {
        val js = web("save-words.mjs")
        val block = js.substringAfter("export const SAVE_WORDS = {").substringBefore("\n};")
        val webWords = Regex("""^\s+(\w+): (['"])(.*)\2,$""", RegexOption.MULTILINE).findAll(block)
            .associate { it.groupValues[1] to it.groupValues[3].replace("\\'", "'") }
        assertEquals("the same keys", webWords.keys.sorted(), SaveWords.WORDS.keys.sorted())
        for ((k, v) in webWords) assertEquals(k, v, SaveWords.WORDS[k])
    }

    /** Android's regex engine (ICU) refuses a literal "}" left bare after an escaped "{", which the JVM here accepts. */
    @Test
    fun launcherPatternsAreAndroidSafe() {
        val bare = Regex("""\\\{[^"]*?[^\\]\}""")
        val found = File("src/main/java").walkTopDown().filter { it.extension == "kt" }.flatMap { f ->
            Regex("Regex\\(\"\"\"(.*?)\"\"\"").findAll(f.readText()).map { it.groupValues[1] }.filter { bare.containsMatchIn(it) }.map { "${f.name}: $it" }
        }.toList()
        assertEquals(emptyList<String>(), found)
    }

    @Test
    fun fieldsFillIn() {
        assertEquals("Save 2 changed in two places", SaveWords.words("conflictTitle", "name" to "Save 2"))
        assertEquals("In use on Pixel 8", SaveWords.lockLine("Pixel 8", null))
        assertEquals("This save was taken over on another device. Progress and unlocks since your last sync were discarded.", SaveWords.overridden("", null))
        // The takeover notice names the time when the server gives it, as on the website (docs/SAVES.md, "Locks").
        val at = Instant.now().toString()
        assert(SaveWords.overridden("Pixel 8", at).startsWith("This save was taken over on Pixel 8 at ")) { SaveWords.overridden("Pixel 8", at) }
    }

    @Test
    fun theListLineIsTheWebsites() {
        val now = Instant.parse("2026-11-06T12:00:00Z")
        val s = Summary("PLAYER_SHIP_HARD_2", "PLAYER_SHIP_HARD_2", 3, 120, 25, 30, 3900)
        assertEquals("The Kestrel · sector 3 · 120 scrap · hull 25/30 · 1 h 5 min · 2 h ago", SaveWords.summaryLine(true, s, "2026-11-06T10:00:00Z", now))
        assertEquals("Empty", SaveWords.summaryLine(false, s, null, now))
        assertEquals("Run in progress", SaveWords.summaryLine(true, Summary(), null, now))
        assertEquals("My ship · 40 s · just now", SaveWords.summaryLine(true, Summary(ship = "My ship", playSeconds = 40), "2026-11-06T11:59:30Z", now))
        assertEquals("3 d ago", ftl.android.app.ui.ago("2026-11-03T12:00:00Z", now))
    }

    /** A list in order carries no badges: a badge is only for a sync state that differs from the list's own line. */
    @Test
    fun aRowIsBadgedOnlyWhenItsSyncStateDiffers() {
        // without an account no save is anywhere else: "On this device only" is said once, above the list
        for (status in listOf(null, ftl.saves.SyncStatus.PENDING, ftl.saves.SyncStatus.CONFLICT))
            assertEquals(null, SaveWords.syncBadge(signedIn = false, status = status, dirty = true, cloudOnly = false))
        assertEquals(null, SaveWords.syncBadge(true, ftl.saves.SyncStatus.SYNCED, dirty = false, cloudOnly = false))
        assertEquals("Not synced", SaveWords.syncBadge(true, null, dirty = true, cloudOnly = false))
        assertEquals("Not synced", SaveWords.syncBadge(true, ftl.saves.SyncStatus.PENDING, dirty = false, cloudOnly = false))
        assertEquals("Changed in two places", SaveWords.syncBadge(true, ftl.saves.SyncStatus.CONFLICT, dirty = true, cloudOnly = false))
        assertEquals("Taken over", SaveWords.syncBadge(true, ftl.saves.SyncStatus.OVERRIDDEN, dirty = false, cloudOnly = false))
        assertEquals("Deleted elsewhere", SaveWords.syncBadge(true, ftl.saves.SyncStatus.DELETED, dirty = false, cloudOnly = false))
        assertEquals("Cloud", SaveWords.syncBadge(true, ftl.saves.SyncStatus.CLOUD, dirty = false, cloudOnly = true))
        // the website's badge rule is the same (web/saves-ui.mjs statusBadge): none in local-only mode
        assert(web("saves-ui.mjs").contains("if (local) return null;"))
    }

    /** "Last played on" names another device only; this device's own play needs no line. */
    @Test
    fun lastPlayedNamesAnotherDeviceOnly() {
        val here = ftl.saves.PlayedOn("android", "Pixel 8", "device-a", "2026-11-06T10:00:00Z")
        assertEquals(null, SaveWords.playedElsewhere(here, "device-a"))
        assertEquals("Last played on Pixel 8", SaveWords.playedElsewhere(here, "device-b"))
        assertEquals(null, SaveWords.playedElsewhere(null, "device-b"))
        assertEquals(null, SaveWords.playedElsewhere(here.copy(device = " "), "device-b"))
    }

    @Test
    fun aModIsNamedWithItsVersion() {
        assertEquals("Multiverse Data 5.5.1", modName(ftl.saves.ModFile("Multiverse Data", "5.5.1", "a".repeat(64), 1, true)))
        assertEquals("tweaks.ftl", modName(ftl.saves.ModFile("tweaks.ftl", "", "b".repeat(64), 1, false)))
    }

    @Test
    fun stockShipNamesAreTheWebsites() {
        val js = web("saves-ui.mjs").substringAfter("const STOCK_SHIPS = {").substringBefore("};")
        val webShips = Regex("""(PLAYER_SHIP_\w+): '([^']+)'""").findAll(js).associate { it.groupValues[1] to it.groupValues[2] }
        assertEquals(10, webShips.size)
        for ((id, name) in webShips) {
            assertEquals(id, name, ftl.android.app.ui.shipLabel(id))
            assertEquals(id, name, ftl.android.app.ui.shipLabel(id + "_3"))
        }
        assertEquals("PLAYER_SHIP_MOD", ftl.android.app.ui.shipLabel("PLAYER_SHIP_MOD"))
    }
}
