package ftl.browser

import xyz.znix.xftl.game.InGameState
import kotlin.random.Random

/**
 * Diagnostics-only helpers for screenshot comparisons against the original game.
 * Nothing here is reachable from player input.
 */
object BrowserParity {
    /** A short JSON summary of a parsed original save: beacon, enemy event and crew owners. */
    fun describeSave(data: xyz.znix.xftl.vanillasave.VanillaSaveData): String {
        val beacon = data.beacons.getOrNull(data.currentBeaconId)
        val crew = data.ship.crew.joinToString(",") {
            "{\"name\":${BrowserDebug.quote(it.name)},\"race\":${BrowserDebug.quote(it.race)},\"player\":${it.isPlayer},\"room\":${it.roomId},\"square\":${it.roomSquare}}"
        }
        return "{\"beacon\":${data.currentBeaconId},\"beacons\":${data.beacons.size}," +
            "\"enemy\":${beacon?.enemyPresent},\"event\":${BrowserDebug.quote(beacon?.shipEventId ?: "")}," +
            "\"seed\":${beacon?.shipEventSeed},\"nearby\":${BrowserDebug.quote(data.enemyShip?.blueprint ?: "")}," +
            "\"nearbyHull\":${data.enemyShip?.hull},\"nearbyCrew\":${data.enemyShip?.crew?.size},\"crew\":[$crew]}"
    }

    /**
     * Open the named event's dialogue showing the text that contains [needle], so a screenshot shows the text the
     * original chose. EventCreator picks the event's text from the global stream, so a text list is narrowed to that
     * text for this one showing and then put back as it was.
     */
    fun showEvent(game: InGameState, name: String, needle: String): Boolean {
        // Event lists resolve to a random member, so retry until one can match.
        repeat(200) {
            val event = game.eventManager[name].resolve()
            val text = event.text ?: return@repeat
            val list = text as? xyz.znix.xftl.sector.TextList
            if (list == null) {
                if (needle !in text.resolve(Random(0))) return@repeat
                game.shipUI.showEventDialogue(event, 0)
                return true
            }
            val index = list.items.indexOfFirst { needle in ((it as? xyz.znix.xftl.sector.EventText)?.localised ?: "") }
            if (index < 0) return@repeat
            val state = list.stateToString()
            list.loadState("$index;")
            try {
                game.shipUI.showEventDialogue(event, 0)
            } finally {
                list.loadState(state)
            }
            return true
        }
        return false
    }
}
