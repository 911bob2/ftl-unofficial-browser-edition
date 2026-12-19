package ftl.browser

import xyz.znix.xftl.game.Difficulty
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.touchCooldownMaskTop
import xyz.znix.xftl.hs.systems.HsArtillery
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.Artillery

/**
 * The artillery charges by
 * itself whenever it has power, enemy or not, and fires by itself at a hostile enemy. Compared over time with recorded
 * runs of the original (vanilla 1.6.14 and Hyperspace 1.23.2):
 * - ArtillerySystem::OnLoop (1.6.14 0x634f20) runs ProjectileFactory::Update (0x40dc80) every frame with the cooldown
 *   modifier 1.5 - 0.25 power (SetCooldownModifier 0x40cd10 keeps the charged share): one charge second a second at
 *   every power, a full charge in 50/40/30/20 s for a 40 s weapon at one..four bars, at a beacon with no ship too;
 * - a full charge waits (nothing to fire at, a ship that is not hostile, a cloaked target: Update charges nothing while
 *   the target's IsCloaked) and fires on the first frame there is a hostile, visible target, then starts again from 0;
 * - unpowered it drains six charge seconds a second, a hacking pulse one; a jump empties it (ArtillerySystem::Jump
 *   0x634bf0); a save keeps it (ProjectileFactory::SaveState);
 * - Hyperspace's targetable artillery (ARTILLERY_ORDER) charges the same way and waits for the player's aim.
 * Both layouts: the mouse box's bar and the touch box's mask follow the real charge from the bottom up.
 */
internal object GameplayParityR32ChargeChecks {
    private const val DT = 1f / 30
    private var stage = ""

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val touchWas = TouchMode.enabled
        val results = ArrayList<String>()
        val failures = ArrayList<String>()
        fun case(name: String, block: () -> String) {
            stage = ""
            try {
                results += block()
            } catch (e: Throwable) {
                failures += name + (if (stage.isEmpty()) "" else " ($stage)") + ": " + (e.message ?: e::class.simpleName)
            }
        }
        val known = main.gameContent.blueprintManager.blueprints.keys
        try {
            if ("PLAYER_SHIP_FED" !in known) return "r32 artillery charge: no PLAYER_SHIP_FED"
            case("alone") { alone(main, container) }
            case("ships") { ships(main, container) }
            case("cloak") { cloak(main, container) }
            case("jump and save") { jumpAndSave(main, container) }
            case("bars") { bars(main, container) }
            if (xyz.znix.xftl.hs.HS.active) case("targetable") { targetable(main, container) }
        } finally {
            TouchMode.enabled = touchWas
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { failures.joinToString(" | ") }
        return "r32 artillery charge: " + results.joinToString("; ")
    }

    private fun near(a: Float, b: Float, tol: Float = 0.05f) = Math.abs(a - b) <= tol
    private fun f2(v: Float) = Math.round(v * 100f) / 100f

    /** A new run in the Federation cruiser, unpaused, its artillery at four levels with power to spare. */
    private fun game(main: MainGame, container: GameContainer, touch: Boolean = false): Pair<InGameState, Artillery> {
        TouchMode.enabled = touch
        val state = BrowserGameplayParityDiagnostics.fresh(main, container, "PLAYER_SHIP_FED")
        if (state.isPaused && !state.shipUI.isWindowOpen) state.toggleQuickPause()
        state.player.purchasedReactorPower = 25
        state.player.update(0f)
        val art = state.player.artillery.firstOrNull() ?: error("no artillery")
        art.energyLevels = 4
        state.debugFlags.fastWeaponCharge.set = false
        return Pair(state, art)
    }

    /** The player's power clicks, down to nothing and up to [p]. */
    private fun power(state: InGameState, art: Artillery, p: Int) {
        repeat(6) { art.decreasePower() }
        repeat(p) { art.increasePower() }
        state.player.update(0f)
        check(art.powerSupplied == p) { "power ${art.powerSupplied}, wanted $p" }
    }

    /** A hacking pulse on [art] as a landed drone's leaves it, or its end: iHackEffect 2 with bUnderAttack. */
    private fun hack(art: Artillery, on: Boolean) {
        art.hsHackLevel = if (on) 2 else 0
        xyz.znix.xftl.hs.systems.HsSystemState.of(art).underAttack = if (on) true else null
    }

    private fun run(main: MainGame, container: GameContainer, state: InGameState, seconds: Float) {
        var left = seconds
        while (left > 1e-4f) {
            val dt = minOf(DT, left)
            main.update(container, dt)
            check(!state.shipUI.isWindowOpen) { "a window opened: ${state.shipUI.diagnosticWindow}" }
            if (state.isPaused) state.toggleQuickPause()
            left -= dt
        }
    }

    private fun charge(art: Artillery) = art.browserCooldown.first
    private fun goal(art: Artillery) = art.browserCooldown.second

    /** No ship at the beacon: one charge second a second at every power, full and held, unpowered and hacked drains. */
    private fun alone(main: MainGame, container: GameContainer): String {
        val (state, art) = game(main, container)
        check(state.enemy == null) { "a ship at the start beacon" }
        val base = art.browserWeapon.chargeTime
        val rates = ArrayList<Float>()
        for (p in 1..4) {
            stage = "power $p"
            power(state, art, p)
            art.browserSetCharge(0f)
            run(main, container, state, 5f)
            check(near(goal(art), base * (1.5f - 0.25f * p), 0.01f)) { "full charge ${goal(art)} s at power $p, ${base * (1.5f - 0.25f * p)}" }
            check(near(charge(art), 5f)) { "${f2(charge(art))} charge seconds after 5 s at power $p, 5" }
            rates += charge(art) / 5f
        }
        stage = "full and held"
        power(state, art, 4)
        art.browserSetCharge(0f)
        val shots = art.browserShots
        var full = -1f
        var t = 0f
        while (t < 26f) {
            run(main, container, state, DT); t += DT
            if (full < 0f && art.touchCharge >= 1f) full = t
        }
        check(near(full, goal(art), 2 * DT)) { "full after ${f2(full)} s at four bars, ${goal(art)}" }
        check(art.touchCharge >= 1f && art.browserShots == shots) { "the full charge did not wait (charge ${art.touchCharge}, shots ${art.browserShots - shots})" }
        stage = "unpowered"
        power(state, art, 0)
        run(main, container, state, 4f)
        check(near(goal(art), 1.5f * base, 0.01f) && near(charge(art), 1.5f * base - 24f, 0.2f)) { "unpowered: ${f2(charge(art))}/${goal(art)} after 4 s, ${1.5f * base - 24f}" }
        stage = "hacked"
        power(state, art, 2)
        art.browserSetCharge(0.5f)
        // a hacking pulse as a landed drone's leaves it: iHackEffect 2 with bUnderAttack (ArtillerySystem::OnLoop hands the
        // weapon bUnderAttack ? iHackEffect : 0)
        hack(art, true)
        val before = charge(art)
        run(main, container, state, 4f)
        hack(art, false)
        check(near(charge(art), before - 4f, 0.1f)) { "hacked: ${f2(before)} -> ${f2(charge(art))} in 4 s, ${f2(before - 4f)}" }
        stage = ""
        return "alone: ${rates.joinToString("/") { f2(it).toString() }} charge s/s at 1..4 bars, full at ${f2(full)} s and held, unpowered and hacked drain"
    }

    /** A ship that is not hostile is not fired at; a hostile one is, at once and then every full charge. */
    private fun ships(main: MainGame, container: GameContainer): String {
        val (state, art) = game(main, container)
        power(state, art, 4)
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noDmg.set = true
        check(state.enemy != null) { "no enemy" }
        stage = "neutral"
        state.browserEndHostility()
        art.browserSetCharge(1f)
        var shots = art.browserShots
        run(main, container, state, 8f)
        check(art.browserShots == shots && art.touchCharge >= 1f) { "fired at a ship that is not hostile (${art.browserShots - shots} volleys)" }
        stage = "hostile"
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        art.browserSetCharge(1f)
        shots = art.browserShots
        run(main, container, state, 2 * DT)
        check(art.browserShots == shots + 1) { "a full charge did not fire at once at a hostile ship" }
        var t = 0f
        var next = -1f
        while (t < 25f && next < 0f) {
            state.enemy?.let { it.health = it.maxHealth }
            run(main, container, state, DT); t += DT
            if (art.browserShots == shots + 2) next = t
        }
        check(near(next, goal(art), 2 * DT)) { "second volley after ${f2(next)} s at four bars, ${goal(art)}" }
        stage = ""
        return "ships: none at a neutral ship, at once and every ${f2(next)} s at a hostile one"
    }

    /** The target's cloak stops the charge and holds a full one; the volley goes once the cloak is down. */
    private fun cloak(main: MainGame, container: GameContainer): String {
        val (state, art) = game(main, container)
        power(state, art, 4)
        var enemy: xyz.znix.xftl.Ship? = null
        for (spec in state.eventManager.getShips().sortedBy { it.name }) {
            state.debugSpawnShip(spec, Difficulty.NORMAL, 6, 71)
            val e = state.enemy ?: continue
            if (e.cloaking != null) { enemy = e; break }
        }
        checkNotNull(enemy) { "fixture: no enemy with a cloak" }
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noDmg.set = true
        val cloak = enemy.cloaking!!
        stage = "cloaked"
        repeat(cloak.energyLevels) { cloak.increasePower() }
        enemy.update(0f)
        art.browserSetCharge(0.5f)
        cloak.activateCloak()
        run(main, container, state, 2 * DT)
        check(enemy.isCloakActive) { "fixture: the cloak did not start" }
        val held = charge(art)
        run(main, container, state, 2f)
        check(enemy.isCloakActive) { "fixture: the cloak ended within 2 s" }
        check(near(charge(art), held, 0.01f)) { "charged ${f2(charge(art) - held)} s while the target was cloaked" }
        art.browserSetCharge(1f)
        val shots = art.browserShots
        run(main, container, state, 1f)
        check(art.browserShots == shots && art.touchCharge >= 1f) { "fired at a cloaked target" }
        stage = "uncloaked"
        var t = 0f
        while (enemy.isCloakActive && t < 30f) { run(main, container, state, DT); t += DT }
        check(!enemy.isCloakActive) { "fixture: the cloak never ended" }
        run(main, container, state, 2 * DT)
        check(art.browserShots == shots + 1) { "no volley when the cloak went down" }
        stage = ""
        return "cloak: charge held while the target is cloaked, the volley when it is not"
    }

    /** A jump empties the charge; a save keeps it. */
    private fun jumpAndSave(main: MainGame, container: GameContainer): String {
        val (state, art) = game(main, container)
        power(state, art, 2)
        stage = "save"
        art.browserSetCharge(0.4f)
        val loaded = BrowserGameplayParityDiagnostics.reload(main, state)
        val art2 = loaded.player.artillery.first()
        check(near(art2.touchCharge, 0.4f, 0.001f)) { "charge ${art2.touchCharge} after a save and load, 0.4" }
        stage = "jump"
        if (loaded.isPaused && !loaded.shipUI.isWindowOpen) loaded.toggleQuickPause()
        art2.browserSetCharge(1f)
        val target = loaded.currentBeacon.neighbours.first()
        loaded.beginJumpOut(target)
        check(art2.touchCharge < 0.01f) { "charge ${art2.touchCharge} as the jump starts" }
        stage = ""
        return "jump empties, save keeps"
    }

    /** A real charge from empty to full at one and four bars: the mouse bar and the touch mask rise with it. */
    private fun bars(main: MainGame, container: GameContainer): String {
        val graphics = BrowserEngine.diagnosticGraphics()
        val out = ArrayList<String>()
        for (touch in listOf(false, true)) for (p in listOf(1, 4)) {
            stage = "${if (touch) "touch" else "mouse"} power $p"
            val (state, art) = game(main, container, touch)
            power(state, art, p)
            art.browserSetCharge(0f)
            val total = goal(art)
            var lastHeight = -1
            var lastTop = Int.MAX_VALUE
            var samples = 0
            var t = 0f
            while (t < total + 1f) {
                main.render(container, graphics)
                val f = art.touchCharge
                if (!touch) {
                    val drawn = art.browserBarDrawn ?: error("no mouse bar")
                    check(drawn.height >= lastHeight) { "the bar went down from $lastHeight to ${drawn.height} px while charging" }
                    lastHeight = drawn.height
                } else {
                    val hud = state.shipUI.touch ?: error("no touch HUD")
                    val drawn = hud.diagnosticCooldownBars[art] ?: error("no touch bar at charge $f")
                    check(drawn.first == 5 - p) { "bar_${drawn.first} at power $p, bar_${5 - p}" }
                    val mask = state.getImg("img/ipad/systemUI/bar_${5 - p}_mask.png")
                    check(drawn.second == touchCooldownMaskTop(5 - p, f, mask.height)) { "mask from row ${drawn.second} at charge $f" }
                    // -1: nothing charged yet, no mask drawn.
                    if (drawn.second < 0) check(f <= 0f) { "no mask at charge $f" }
                    else {
                        check(drawn.second <= lastTop) { "the mask went down from row $lastTop to ${drawn.second} while charging" }
                        lastTop = drawn.second
                    }
                }
                samples++
                run(main, container, state, 1f); t += 1f
            }
            check(art.touchCharge >= 1f) { "not full after ${f2(t)} s" }
            out += "${if (touch) "touch" else "mouse"} p$p $samples frames"
        }
        TouchMode.enabled = false
        stage = ""
        return "bars: " + out.joinToString(", ")
    }

    /** Hyperspace's targetable artillery: the same charge, and a full one waits for the player's aim. */
    private fun targetable(main: MainGame, container: GameContainer): String {
        val (state, art) = game(main, container)
        power(state, art, 4)
        state.player.addBlueprint(state.blueprintManager[HsArtillery.AUGMENT] as xyz.znix.xftl.Blueprint, true)
        check(HsArtillery.manual(state.player)) { "not targetable with ${HsArtillery.AUGMENT}" }
        state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
        state.debugFlags.noEnemyFire.set = true
        state.debugFlags.noDmg.set = true
        art.browserSetCharge(0f)
        val shots = art.browserShots
        run(main, container, state, 5f)
        check(near(charge(art), 5f)) { "${f2(charge(art))} charge seconds after 5 s, 5" }
        run(main, container, state, 20f)
        check(art.touchCharge >= 1f && art.browserShots == shots) { "the targetable artillery fired without an aim (${art.browserShots - shots})" }
        return "targetable: charges 1 s/s, waits full for the aim"
    }

    /**
     * The comparison probe (`r32-charge`): the scenarios above as rows of time, power, charge seconds, full-charge seconds
     * and volleys, every half second, for comparison with the original.
     */
    fun trace(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val rows = ArrayList<String>()
        try {
            val (state, art) = game(main, container)
            var t = 0f
            fun row(tag: String) {
                val e = state.enemy
                val es = if (e == null) "none" else (if (state.isEnemyHostile) "H" else "N") + (if (e.isCloakActive) "C" else "") + "/" + e.health
                rows += "R32C $tag t=${f2(t)} p=${art.powerSupplied} c=${f2(charge(art))}/${f2(goal(art))} shots=${art.browserShots} e=$es"
            }
            fun go(seconds: Float, tag: String) {
                var left = seconds
                var k = 0
                while (left > 1e-4f) {
                    val before = art.browserShots
                    run(main, container, state, DT); t += DT; left -= DT; k++
                    if (art.browserShots != before) row("shot")
                    if (k % 15 == 0) row("s")
                }
                row(tag)
            }
            for (p in 1..4) { power(state, art, p); art.browserSetCharge(0f); row("set"); go(5f, "A$p") }
            power(state, art, 4); art.browserSetCharge(0f); row("set"); go(26f, "B")
            power(state, art, 0); row("set"); go(4f, "C")
            power(state, art, 2); art.browserSetCharge(0.5f); hack(art, true); row("set"); go(4f, "D"); hack(art, false)
            power(state, art, 4)
            state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
            state.debugFlags.noEnemyFire.set = true
            state.debugFlags.noDmg.set = true
            state.browserEndHostility()
            art.browserSetCharge(1f); row("set"); go(10f, "E1")
            state.debugSpawnShip(state.eventManager.getShip("PIRATE"), Difficulty.NORMAL, 0, 71)
            state.debugFlags.noEnemyFire.set = true
            art.browserSetCharge(1f); row("set"); go(25f, "F1")
        } finally {
            TouchMode.enabled = false
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        return rows.joinToString("\n")
    }
}
