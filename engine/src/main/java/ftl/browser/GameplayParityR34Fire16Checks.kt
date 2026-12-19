package ftl.browser

import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.hangar.SelectShipState
import xyz.znix.xftl.hs.HS
import xyz.znix.xftl.hs.ship.HsHangarShip
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.sys.Input

/**
 * The hangar's ShipManager and the profile.
 *
 * A. The hangar's preview counts nothing of a run. The original's crew hired statistic, ScoreKeeper::AddCrew (1.6.9
 *    0x4417b0), is called by WorldManager::CreateNewGame (each starting crew member), WorldManager::ModifyResources (an
 *    event's crew) and CrewStoreBox::Purchase only, never by ShipManager::AddCrewMember (0x49c1b0), with which
 *    ShipBuilder adds the shown ship's crew; Hyperspace hooks none of them. So opening the hangar and switching ships
 *    change no lifetime statistic.
 */
internal object GameplayParityR34Fire16Checks {
    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val viewWas = BrowserEngine.diagnosticView()
        val tutorialWas = main.profile.listTutorialState
        try {
            TouchMode.enabled = false
            BrowserEngine.viewSize(1280, 720)
            return "hangar preview and profile ok: " + preview(main, container)
        } finally {
            main.profile.listTutorialState = tutorialWas
            BrowserEngine.resetInput()
            TouchMode.enabled = touchWas
            BrowserEngine.viewSize(viewWas[0], viewWas[1])
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
    }

    /** The frame step these checks run at: 50125 / 3e6 s (about 1/60 s). */
    private const val CAPTURE_STEP = 50125f / 3000000f

    private fun frames(main: MainGame, container: GameContainer, n: Int) {
        val graphics = BrowserEngine.diagnosticGraphics()
        repeat(n) {
            BrowserEngine.step(CAPTURE_STEP)
            main.render(container, graphics)
            xyz.znix.xftl.rendering.DrawQueue.drain()
        }
    }

    private fun press(main: MainGame, container: GameContainer, key: Int) {
        BrowserEngine.key(key, 0, true)
        frames(main, container, 1)
        BrowserEngine.key(key, 0, false)
    }

    /**
     * A: the hangar opened and switched twice with Right leaves the profile as it was. With Hyperspace's Lua the hangar
     * builds the shown ship with its crew as it opens and on a switch; the result counts its ShipManagers.
     */
    private fun preview(main: MainGame, container: GameContainer): String {
        val profile = main.profile
        // the list's tutorial is a profile write of the hangar's own (ShipBuilder::OnRender), not a statistic
        profile.listTutorialState = 2
        val before = BrowserXml.write(profile.snapshot())
        val crewBefore = profile.browserLifetimeCrew
        val built = ArrayList<xyz.znix.xftl.Ship>()
        fun note() {
            HsHangarShip.current()?.let { s -> if (built.none { it === s }) built += s }
        }
        main.switchToShipSelect()
        val hangar = main.currentState as? SelectShipState ?: error("the hangar did not open: ${main.currentState}")
        note()
        frames(main, container, 2)
        repeat(2) {
            press(main, container, Input.KEY_RIGHT)
            frames(main, container, 2)
            note()
        }
        val after = BrowserXml.write(profile.snapshot())
        check(after == before) {
            "the hangar's preview (${hangar.selectedShipId}) changed the profile: crew hired $crewBefore -> " +
                "${profile.browserLifetimeCrew}, ${BrowserRunStatisticsDiagnostics.firstChange(before, after)}; the " +
                "original's ShipBuilder adds the shown ship's crew with ShipManager::AddCrewMember, which counts none " +
                "(ScoreKeeper::AddCrew is called by CreateNewGame, ModifyResources and CrewStoreBox::Purchase only)"
        }
        if (!HS.luaActive) return "no hangar ShipManager without Hyperspace's Lua; the hangar and two switches left the profile as it was"
        val shown = built.joinToString(", ") { "${it.type.name} with ${it.crew.size} crew" }
        check(built.isNotEmpty() && built.all { it.crew.isNotEmpty() }) {
            "the hangar built no ShipManager with crew: [$shown] (${HsHangarShip.lastError})"
        }
        return "the hangar's ShipManagers ${built.size}: $shown; the profile, its crew hired $crewBefore, as it was"
    }
}
