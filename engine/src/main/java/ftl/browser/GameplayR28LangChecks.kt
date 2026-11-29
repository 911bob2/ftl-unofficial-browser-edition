package ftl.browser

import xyz.znix.xftl.Languages
import xyz.znix.xftl.Translator
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.LanguageSwitch
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.sector.CreatedEvent
import xyz.znix.xftl.sector.Event
import xyz.znix.xftl.sector.EventText
import xyz.znix.xftl.sector.IEventText
import xyz.znix.xftl.sector.Sector
import xyz.znix.xftl.sector.TextList
import xyz.znix.xftl.sys.GameContainer

/**
 * Round 28 report 1 (Android, Simplified Chinese, vanilla): event descriptions and choices showed in English while the
 * rest of the game was Chinese, until the main menu and Continue, and again later in the run.
 *
 * The original keeps an event's text and its choices' texts as text ids (TextString) and looks them up when the choice
 * box is made: WorldManager::CreateChoiceBox (1.6.14 0x616680) calls TextLibrary::GetText (0x5cbf30) with the current
 * language for each choice whose text is not literal, and TextString::GetText (0x77a7d0) for the event's text before
 * CommandGui::NewLocation. So whatever the language was when the data was read, the box is in the language chosen now.
 * Ours looked each id up once, when the events were read with the game content, so a language picked after that (the
 * first-start language list of a new install, the options, the console's LANG) left every event made from the data in
 * the old language; events restored from a save were looked up again, which is why Continue fixed them for a while.
 *
 * This switches the language the way the first-start list and the options do (LanguageSwitch) after the content was
 * made, then reads every event text with an id: the data's templates (events, nested events, choices, text lists),
 * events created before the switch, the beacons of a new run and of later sectors, the open choice box, and the same
 * after a save and Continue. Each must read the chosen language's text; English comes back after switching back.
 */
internal object GameplayR28LangChecks {
    private const val LANG = "zh-Hans"

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val before = main.gameContent.translator.language
        try {
            return eventTextFollowsLanguage(main, container)
        } finally {
            LanguageSwitch.apply(main, before, persist = false)
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /** Every event text with an id, checked against the current language. */
    private class Audit(val tr: Translator) {
        var texts = 0
        var translated = 0
        val wrong = LinkedHashMap<String, String>()
        private val seen = HashSet<Any>()

        fun text(t: IEventText?, where: String) {
            when (t) {
                is TextList -> t.items.forEach { text(it, where) }
                is EventText -> {
                    val id = t.id ?: return
                    if (!seen.add(t)) return
                    texts++
                    val want = tr[id]
                    if (want != tr.getIn("en", id)) translated++
                    if (t.localised != want) wrong.putIfAbsent("$where:$id", t.localised.take(48))
                }
            }
        }

        fun created(e: CreatedEvent?, where: String) {
            if (e == null || !seen.add(e)) return
            text(e.text, where)
            for (c in e.choices) {
                text(c.text, where)
                created(c.event, where)
            }
        }

        fun sector(s: Sector, where: String) = s.beacons.forEach { created(it.createdEvent, where) }

        fun summary(): String = "$texts texts ($translated translated)"
    }

    private fun eventTextFollowsLanguage(main: MainGame, container: GameContainer): String {
        // Events created in the language the content was made in (English in the automated runs, like a new install).
        val early = BrowserGameplayParityDiagnostics.fresh(main, container)
        val earlySector = early.currentBeacon.sector

        // The first-start list (LanguageSelectState) and the options both switch through LanguageSwitch.
        LanguageSwitch.apply(main, LANG, persist = false)
        check(Languages.current == LANG && main.gameContent.translator.language == LANG) { "the language did not switch" }
        val tr = main.gameContent.translator
        val failures = ArrayList<String>()
        val notes = ArrayList<String>()
        fun audit(name: String, block: (Audit) -> Unit) {
            val a = Audit(tr)
            block(a)
            notes += "$name ${a.summary()}"
            if (a.wrong.isNotEmpty())
                failures += "$name: ${a.wrong.size} of ${a.texts} not in $LANG (" +
                    a.wrong.entries.take(6).joinToString(", ") { "${it.key}='${it.value}'" } + ")"
        }

        audit("templates") { a -> main.gameContent.eventManager.diagnosticTexts.forEach { a.text(it, "data") } }
        audit("createdBeforeSwitch") { a -> a.sector(earlySector, "s1") }

        // A run started after the switch: its first sector, two later ones, the open choice box.
        var state = BrowserGameplayParityDiagnostics.fresh(main, container)
        audit("newRun") { a ->
            a.sector(state.currentBeacon.sector, "s1")
            for (column in 1..2) a.sector(nextSector(state, column), "s${column + 1}")
        }
        val box = choiceBox(state)
        if (box != null) failures += box

        // Save and Continue: the restored sector, then a sector made after the load.
        state = BrowserGameplayParityDiagnostics.reload(main, state)
        audit("continued") { a ->
            a.sector(state.currentBeacon.sector, "loaded")
            a.sector(nextSector(state, 3), "s4")
        }

        // Back to English: the same template reads English again.
        val probe = escortText(state)
        LanguageSwitch.apply(main, "en", persist = false)
        if (probe != null && probe.localised != tr.getIn("en", probe.id!!))
            failures += "back to English: ${probe.id}='${probe.localised.take(48)}'"

        check(failures.isEmpty()) { "event texts not in the chosen language: " + failures.joinToString(" | ") }
        return "eventTextFollowsLanguage ($LANG after the content was made: ${notes.joinToString(", ")}; choice box " +
            (if (probe == null) "n/a" else "ok") + "; English again after switching back)"
    }

    private fun nextSector(state: InGameState, column: Int): Sector {
        val map = state.gameMap
        return map.generateSector(map.sectors[column.coerceAtMost(map.sectors.size - 1)][0], state)
    }

    /** The report's event (vanilla's civilian escort) when the data has it with translated text ids. */
    private fun escortTemplate(state: InGameState): Event? {
        val e = state.eventManager.getOrNull("ESCORT_BEACON") as? Event ?: return null
        val t = e.text as? EventText ?: return null
        val id = t.id ?: return null
        return e.takeIf { state.translator.getIn(LANG, id) != state.translator.getIn("en", id) }
    }

    private fun escortText(state: InGameState): EventText? = escortTemplate(state)?.text as? EventText

    /** The choice box of the report's screenshot, as the player sees it: its text and its choices. */
    private fun choiceBox(state: InGameState): String? {
        val event = escortTemplate(state) ?: return null
        val tr = state.translator
        state.eventManager.withoutLastingUse { state.shipUI.showEventDialogue(event, 77) }
        val box = state.shipUI.diagnosticDialogue ?: return "choice box: ESCORT_BEACON did not open"
        val want = tr[(event.text as EventText).id!!]
        val problems = ArrayList<String>()
        if (!box.mainText.startsWith(want)) problems += "text '${box.mainText.take(48)}'"
        val shown = box.diagnosticChoices().map { it.first }
        val wanted = event.choices.mapNotNull { (it.text as? EventText)?.id }.map { tr[it] }
        for (s in shown) if (!s.contains(Regex("[\\u4e00-\\u9fff]"))) problems += "choice '${s.take(40)}'"
        if (shown.none { it in wanted }) problems += "choices $shown, wanted any of $wanted"
        state.shipUI.diagnosticCloseWindow()
        return if (problems.isEmpty()) null else "choice box ESCORT_BEACON: " + problems.joinToString(", ")
    }
}
