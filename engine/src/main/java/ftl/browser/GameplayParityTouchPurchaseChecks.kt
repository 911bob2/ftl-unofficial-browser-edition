package ftl.browser

import xyz.znix.xftl.Blueprint
import xyz.znix.xftl.game.Resource
import xyz.znix.xftl.augments.AugmentBlueprint
import xyz.znix.xftl.crew.CrewBlueprint
import xyz.znix.xftl.crew.LivingCrewInfo
import xyz.znix.xftl.game.InGameState
import xyz.znix.xftl.game.InfoPanel
import xyz.znix.xftl.game.InfoStack
import xyz.znix.xftl.game.MainGame
import xyz.znix.xftl.game.ShipWindow
import xyz.znix.xftl.game.StoreData
import xyz.znix.xftl.game.StoreWindow
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.rendering.Graphics
import xyz.znix.xftl.rendering.NativeFonts
import xyz.znix.xftl.sys.GameContainer
import xyz.znix.xftl.systems.SystemBlueprint
import xyz.znix.xftl.weapons.AbstractWeaponBlueprint
import xyz.znix.xftl.weapons.DroneBlueprint

/**
 * Player report r29 (Android): the touch layout's purchase box (the price and BUY / UPGRADE / SELL) stood off its place or
 * under the wrong box: FIX ALL showed it at the top with no info box, a crew member's under the skills, fuel's 1 too low,
 * an upgrade's under the levels box.
 *
 * The touch layout's rule: the info boxes are anchored at the window's (600, -25) (the upgrades' (593, -25)); the
 * description box's frame starts 7 right of and 74 below the anchor (a crew member's 40 higher), 323 wide for an item, a
 * crew member and a repair. The purchase box's button stands 2 under the description box (an augment's 1), the price's
 * box 79 left of the button and 2 above it, 45 high; the button is its label's width and 8 wide, 34 high. Centred: the
 * store's and the sell tab's at the anchor's x + 249 - (button + 95) / 2, the upgrades' at the anchor's x + 79 + (the boxes'
 * width + 18 - button - 95) / 2. What is under the description moves down to make room: the tip and the levels box by
 * 45, the skills by 35; the sell tab has no tip and moves nothing. The box shows only while its button can act (the ship
 * can take the item, a level is left to buy).
 *
 * Checked on a 16:9 phone's touch canvas (1365 x 768), a 20:9 phone's (1707 x 768) and a 4:3 tablet's (1024 x 768), for
 * a weapon, a drone, an augment, a crew member, a system, fuel, both repairs, the sell tab and an upgrade; and what a
 * finger does: an item the ship cannot take is selected without the box, the selection stays over the sell tab and back,
 * BUY that sells an item out leaves its info box without the box until the next touch, a repair at full hull is not
 * selectable, UPGRADE at the last level hides the box. The sell tab's boxes are 323 wide.
 *
 * The store opened again keeps its buy tab: the page and the item picked, with BUY; an info box shown without BUY stays so.
 * The first opening after the ship came to the beacon shows the first page and the item's info box without BUY until the
 * next touch. An item bought, changed in the store or no longer able to act never gets BUY back; another store keeps
 * nothing. The desktop layout draws no purchase box and keeps nothing.
 *
 * Decision R29-D2: with the hold full, a tapped weapon showed its description without BUY and nothing else. The touch layout's rule for an item the ship cannot take (see [cannotTake]): its box still takes the
 * finger and is picked; it keeps its off frame, its name and price turn the picked colour while it is picked, and its
 * info box shows without BUY; no text, sound or tooltip says why.
 */
internal object GameplayParityTouchPurchaseChecks {
    private class Size(val name: String, val w: Int)

    private val sizes = listOf(Size("16:9", 1365), Size("20:9", 1707), Size("tablet", 1024))
    private val graphics: Graphics get() = BrowserEngine.diagnosticGraphics()

    private class Rect(val x: Int, val y: Int, val w: Int, val h: Int) {
        val bottom get() = y + h
        override fun toString() = "$x,$y ${w}x$h"
    }

    private class Column(val text: String) {
        val lines = text.split('\n').filter { it.isNotBlank() }
        fun rect(name: String): Rect? = lines.firstOrNull { it.startsWith("$name ") }?.split(' ')?.drop(1)?.map { it.toInt() }?.let { Rect(it[0], it[1], it[2], it[3]) }
        val first: String get() = lines.firstOrNull() ?: ""
    }

    fun run(main: MainGame, container: GameContainer): String {
        val rng = BrowserRandom.snapshot()
        val nativeRng = NativeRandom.snapshot()
        val canvasW = TouchMode.canvasW
        val touch = TouchMode.enabled
        val failures = ArrayList<String>()
        val results = ArrayList<String>()
        try {
            val state = BrowserGameplayParityDiagnostics.fresh(main, container)
            for (size in sizes) results += sweep(state, size, failures)
            results += desktop(state, failures)
            results += cannotTake(state, failures)
        } finally {
            InfoStack.screenOverride = null
            TouchMode.enabled = touch
            TouchMode.canvasW = canvasW
            BrowserEngine.resetInput()
            BrowserRandom.restore(rng)
            NativeRandom.restore(nativeRng)
        }
        check(failures.isEmpty()) { "${failures.size} broken: " + failures.take(10).joinToString(" | ") }
        return "touch purchase box ok: " + results.joinToString("; ")
    }

    private inline fun <reified T : Blueprint> pick(state: InGameState, vararg names: String, extra: (T) -> Boolean = { true }): T {
        for (n in names) (state.blueprintManager.getOrNull(n) as? T)?.takeIf(extra)?.let { return it }
        return state.blueprintManager.blueprints.values.filterIsInstance<T>().first(extra)
    }

    private fun buttonWidth(state: InGameState, key: String) = NativeFonts.font(state::getFont, 63).measure(state.translator[key]) + 8

    /**
     * The purchase box of [column] against the rule: its button [btnW] wide at [x] (the button's left), 2 under the
     * description ([gap] for an augment); added to [failures] under [what].
     */
    private fun judgeBox(what: String, column: Column, desc: Rect, x: Int, btnW: Int, gap: Int, failures: MutableList<String>) {
        val control = column.rect("control")
        val button = column.rect("button")
        if (control == null || button == null) { failures += "$what: no purchase box drawn (${column.first})"; return }
        val y = desc.bottom + gap
        if (button.x != x || button.y != y || button.w != btnW || button.h != 34)
            failures += "$what: the button at $button, not $x,$y ${btnW}x34 (description $desc)"
        if (control.x != x - 79 || control.y != y - 2 || control.w != btnW + 92 || control.h != 45)
            failures += "$what: the box at $control, not ${x - 79},${y - 2} ${btnW + 92}x45"
    }

    private fun judgeDesc(what: String, column: Column, x: Int, y: Int, w: Int?, failures: MutableList<String>): Rect? {
        val desc = column.rect("description")
        if (desc == null) { failures += "$what: no description box (${column.lines.joinToString(" / ")})"; return null }
        if (desc.x != x || desc.y != y || (w != null && desc.w != w)) failures += "$what: the description at $desc, not $x,$y${if (w != null) " ${w} wide" else ""}"
        return desc
    }

    /** One frame as the game runs it: the finger's hover, then the drawing. */
    private fun frame(store: StoreWindow, g: Graphics): String {
        store.updateUI(-1, -1)
        return store.diagnosticTouchColumn(g)
    }

    private fun sweep(state: InGameState, size: Size, failures: MutableList<String>): String {
        TouchMode.enabled = true
        TouchMode.canvasW = size.w
        InfoStack.screenOverride = intArrayOf(size.w, TouchMode.HUD_H)
        val g = graphics
        val ship = state.player
        val tag = size.name
        val weapon = pick<AbstractWeaponBlueprint>(state, "LASER_BURST_1") { it.tip != null }
        val drone = pick<DroneBlueprint>(state, "COMBAT_1") { it.tip != null }
        val augment = pick<AugmentBlueprint>(state, "SCRAP_COLLECTOR", "AUTO_COOLDOWN")
        val augment2 = pick<AugmentBlueprint>(state, "DRONE_SPEED", "SHIELD_RECHARGE") { it !== augment }
        val system = pick<SystemBlueprint>(state, "cloaking", "teleporter") { s -> ship.systems.none { it.blueprint === s } && ship.systemSlots.any { it.system == s } }
        val race = pick<CrewBlueprint>(state, "human", "engi")
        val buyW = buttonWidth(state, "button_buy")
        var cases = 0

        ship.scrap = 100_000
        ship.augments.clear()
        ship.cargoUpdated()
        val data = StoreData().apply {
            sections += StoreData.Section.WEAPONS; sections += StoreData.Section.AUGMENTS
            sections += StoreData.Section.CREW; sections += StoreData.Section.DRONES
            weapons += weapon; weapons += null; weapons += null
            augments += augment; augments += augment2; augments += null
            crew += LivingCrewInfo(state, race, "Name", 0); crew += null; crew += null
            drones += drone; drones += null; drones += null
            availableResources[Resource.FUEL] = 1
            availableResources[Resource.MISSILES] = 3
            availableResources[Resource.DRONES] = 3
        }
        val store = StoreWindow(state, ship, data) {}
        store.placeIn(size.w, TouchMode.HUD_H)
        store.draw(g)
        val anchorX = store.position.x + 600
        val anchorY = store.position.y - 25
        val descX = anchorX + 7
        val descY = anchorY + 74
        val buyX = anchorX + 249 - (buyW + 95) / 2
        // the item of that kind on the page shown, else on the other page (which is then shown)
        fun item(kind: String): StoreWindow.BuyButton {
            store.diagnosticBuyItems.firstOrNull { it.diagnosticKind.startsWith(kind) }?.let { return it }
            store.secondBuyTab = !store.secondBuyTab
            frame(store, g)
            return store.diagnosticBuyItems.firstOrNull { it.diagnosticKind.startsWith(kind) }
                ?: error("$tag: no store item $kind among ${store.diagnosticBuyItems.map { it.diagnosticKind }}")
        }

        // each kind of item: the description in its place and width, the box under it, what is under it moved down
        fun select(kind: String): Column {
            store.diagnosticTouchSelect(item(kind))
            return Column(frame(store, g))
        }
        run {
            val c = select("weapon-"); cases++
            val desc = judgeDesc("$tag weapon", c, descX, descY, 323, failures) ?: return@run
            judgeBox("$tag weapon", c, desc, buyX, buyW, 2, failures)
            val tip = c.rect("tip")
            if (tip == null || tip.y != desc.bottom + 17 + 45) failures += "$tag weapon: the tip at ${tip}, not 62 under the description (${desc.bottom})"
        }
        run {
            val c = select("augment-${augment.name}"); cases++
            val desc = judgeDesc("$tag augment", c, descX, descY, 323, failures) ?: return@run
            judgeBox("$tag augment", c, desc, buyX, buyW, 1, failures)
        }
        run {
            val c = select("resource-fuel"); cases++
            val desc = judgeDesc("$tag fuel", c, descX, descY, 323, failures) ?: return@run
            judgeBox("$tag fuel", c, desc, buyX, buyW, 2, failures)
        }
        run {
            val c = select("crew-"); cases++
            // the crew member's boxes are 40 higher (Hyperspace's custom store keeps them in place; a vanilla store here)
            val desc = judgeDesc("$tag crew", c, descX, descY - 40, 323, failures) ?: return@run
            judgeBox("$tag crew", c, desc, buyX, buyW, 2, failures)
            val skills = c.rect("skills")
            if (skills == null || skills.y != desc.bottom + 24 + 35) failures += "$tag crew: the skills at $skills, not 59 under the description (${desc.bottom})"
        }
        run {
            // a system: its own width, the levels box 45 lower
            val c = Column(store.diagnosticInfo(g, system, false)); cases++
            val desc = judgeDesc("$tag system", c, descX, descY, null, failures) ?: return@run
            val control = c.rect("control")
            if (control == null || control.x != buyX - 79 || control.y != desc.bottom) failures += "$tag system: the box at $control, not ${buyX - 79},${desc.bottom}"
            val levels = c.rect("levels")
            if (levels == null || levels.y != desc.bottom + 12 + 45) failures += "$tag system: the levels box at $levels, not 57 under the description"
        }
        run {
            // repairs: not selectable at full hull; with damage the repair's own box (323 x 121) and BUY under it
            ship.health = ship.maxHealth
            store.diagnosticTouchSelect(item("repair-repair_all"))
            var c = Column(frame(store, g)); cases++
            if (c.first != "none" || c.rect("control") != null) failures += "$tag repair at full hull: ${c.lines.joinToString(" / ")}"
            ship.health = ship.maxHealth - 3
            for (kind in listOf("repair-repair_one", "repair-repair_all")) {
                c = select(kind); cases++
                val desc = judgeDesc("$tag $kind", c, descX, descY, 323, failures) ?: continue
                if (desc.h != InfoPanel.INFO_HEIGHT_ITEM) failures += "$tag $kind: the description ${desc.h} high, not ${InfoPanel.INFO_HEIGHT_ITEM}"
                judgeBox("$tag $kind", c, desc, buyX, buyW, 2, failures)
            }
            // FIX 1 keeps it selected while the hull is not full; FIX ALL fills it: the info stays, the box goes
            store.diagnosticTouchSelect(item("repair-repair_one"))
            frame(store, g)
            val hull = ship.health
            if (!store.diagnosticTouchPressBuy()) failures += "$tag FIX 1: no BUY to press"
            c = Column(frame(store, g)); cases++
            if (ship.health != hull + 1 || c.first != "selected repair-repair_one_button" || c.rect("control") == null)
                failures += "$tag FIX 1 bought: hull ${ship.health} (was $hull), ${c.lines.joinToString(" / ")}"
            store.diagnosticTouchSelect(item("repair-repair_all"))
            frame(store, g)
            store.diagnosticTouchPressBuy()
            c = Column(frame(store, g)); cases++
            if (ship.health != ship.maxHealth || c.first != "sold repair-repair_all_button" || c.rect("control") != null || c.rect("description") == null)
                failures += "$tag FIX ALL bought: hull ${ship.health} of ${ship.maxHealth}, ${c.lines.joinToString(" / ")}"
        }
        run {
            // an item the ship cannot take is selected with its info and without the box
            repeat(ship.augmentSlotCount) { ship.augments += augment2 }
            ship.cargoUpdated()
            val c = select("augment-${augment.name}"); cases++
            if (!c.first.startsWith("selected ") || c.rect("control") != null || c.rect("description") == null)
                failures += "$tag augment with the slots full: ${c.lines.joinToString(" / ")}"
            ship.augments.clear()
            ship.cargoUpdated()
        }
        run {
            // the selection stays over the sell tab and comes back with the buy tab
            val c0 = select("weapon-")
            store.sellTab = true
            store.draw(g)
            store.sellTab = false
            frame(store, g)
            val c = Column(frame(store, g)); cases++
            if (c.first != c0.first || c.rect("control") == null) failures += "$tag back from the sell tab: ${c.first}, not ${c0.first}"
        }
        run {
            // a page tab drops the selection; the second page's drone: its tip 45 lower
            store.secondBuyTab = false
            frame(store, g)
            store.diagnosticTouchSelect(item("weapon-"))
            frame(store, g)
            store.secondBuyTab = true
            frame(store, g)
            var c = Column(frame(store, g)); cases++
            if (c.first != "none" || c.rect("control") != null) failures += "$tag after the page tab: ${c.lines.joinToString(" / ")}"
            val droneItem = store.diagnosticBuyItems.firstOrNull { it.diagnosticKind.startsWith("drone-") }
            if (droneItem == null) failures += "$tag: no drone on the second page (${store.diagnosticBuyItems.map { it.diagnosticKind }})"
            else {
                store.diagnosticTouchSelect(droneItem)
                c = Column(frame(store, g)); cases++
                val desc = judgeDesc("$tag drone", c, descX, descY, 323, failures)
                if (desc != null) {
                    judgeBox("$tag drone", c, desc, buyX, buyW, 2, failures)
                    val tip = c.rect("tip")
                    if (tip == null || tip.y != desc.bottom + 17 + 45) failures += "$tag drone: the tip at $tip, not 62 under the description (${desc.bottom})"
                }
            }
            store.secondBuyTab = false
            frame(store, g)
        }
        run {
            // BUY that sells the item out: its info stays without the box until the next touch
            for (kind in listOf("weapon-", "resource-fuel")) {
                store.diagnosticTouchSelect(item(kind))
                frame(store, g)
                if (!store.diagnosticTouchPressBuy()) { failures += "$tag $kind: no BUY to press"; continue }
                var c = Column(frame(store, g))
                c = Column(frame(store, g)); cases++
                if (!c.first.startsWith("sold ") || c.rect("control") != null || c.rect("description") == null)
                    failures += "$tag $kind sold out: ${c.lines.joinToString(" / ")}"
                store.diagnosticTouchSelect(item("resource-missiles"))
                c = Column(frame(store, g))
                if (c.first != "selected resource-missiles") failures += "$tag after $kind sold out, the next touch: ${c.first}"
            }
        }
        run {
            // the sell tab: SELL under the description, no tip, nothing moved
            val sellW = buttonWidth(state, "button_sell")
            val c = Column(store.diagnosticInfo(g, weapon, true)); cases++
            // a cargo item's boxes 323 wide, as in the buy tab
            val desc = judgeDesc("$tag sell", c, descX, descY, 323, failures) ?: return@run
            val control = c.rect("control")
            val x = anchorX + 249 - (sellW + 95) / 2
            if (control == null || control.x != x - 79 || control.y != desc.bottom || control.w != sellW + 92 || control.h != 45)
                failures += "$tag sell: the box at $control, not ${x - 79},${desc.bottom} ${sellW + 92}x45"
            if (c.rect("tip") != null) failures += "$tag sell: a tip box"
            store.sellTab = false
        }

        // the store opened again keeps its buy tab: the page and the item picked with BUY
        run {
            // room for the weapon again (the one the sold-out case bought goes): with every box full the weapon box is
            // inactive and shows no BUY (WeaponStoreBox::CanHold, Multiverse too; overflowStorePurchase checks that case)
            ship.removeBlueprint(weapon)
            data.weapons[0] = weapon
            data.augments[0] = augment
            data.availableResources[Resource.FUEL] = 1
            ship.health = ship.maxHealth - 3
            fun reopen(arrived: Boolean = false) = StoreWindow(state, ship, data, arrived) {}.also { it.placeIn(size.w, TouchMode.HUD_H) }
            fun pickIn(w: StoreWindow, kind: String, page2: Boolean = false): StoreWindow.BuyButton? {
                if (w.secondBuyTab != page2) { w.secondBuyTab = page2; frame(w, g) }
                return w.diagnosticBuyItems.firstOrNull { it.diagnosticKind.startsWith(kind) }
            }
            fun touchIn(w: StoreWindow, kind: String, page2: Boolean = false) {
                pickIn(w, kind, page2)?.let { w.diagnosticTouchSelect(it) } ?: run { failures += "$tag: no $kind to pick" }
            }
            fun expect(what: String, c: Column, first: String, box: Boolean) {
                val desc = c.rect("description")
                if (!c.first.startsWith(first) || (c.rect("control") != null) != box || (first != "none" && desc == null))
                    failures += "$tag reopened, $what: ${c.lines.joinToString(" / ")} (want $first, ${if (box) "with" else "without"} BUY)"
                else if (box && desc != null) judgeBox("$tag reopened, $what", c, desc, buyX, buyW, if (first.startsWith("selected augment-")) 1 else 2, failures)
            }

            var w = reopen()
            frame(w, g)
            for (kind in listOf("weapon-", "augment-${augment.name}", "resource-fuel", "repair-repair_one")) {
                touchIn(w, kind)
                frame(w, g)
                w = reopen()
                expect(kind, Column(frame(w, g)), "selected $kind", true); cases++
            }

            // the second page stays shown, its item picked
            touchIn(w, "drone-", page2 = true)
            frame(w, g)
            w = reopen()
            var c = Column(frame(w, g)); cases++
            if (!w.secondBuyTab) failures += "$tag reopened: the first page, not the second"
            expect("a drone on the second page", c, "selected drone-", true)

            // the first opening after the ship came back to the beacon: the first page; the item's info box without BUY
            // until the next touch
            w = reopen(arrived = true)
            c = Column(frame(w, g)); cases++
            if (w.secondBuyTab) failures += "$tag arrived: the second page shown"
            expect("arrived, a drone of the second page", c, "sold drone-", false)
            touchIn(w, "weapon-")
            frame(w, g)
            w = reopen(arrived = true)
            expect("arrived, a weapon", Column(frame(w, g)), "sold weapon-", false); cases++
            touchIn(w, "weapon-")
            expect("arrived, the weapon touched again", Column(frame(w, g)), "selected weapon-", true); cases++

            // bought away: the info box stays without BUY, also in the next window, until the next touch
            w.diagnosticTouchPressBuy()
            frame(w, g)
            w = reopen()
            expect("the weapon bought", Column(frame(w, g)), "sold weapon-", false); cases++
            // the hold as before the purchase, for the next screen size's sweep
            ship.removeBlueprint(weapon)
            touchIn(w, "resource-missiles")
            expect("the next touch after the weapon bought", Column(frame(w, g)), "selected resource-missiles", true); cases++

            // the store's contents changed under the item: nothing picked
            touchIn(w, "augment-${augment.name}")
            frame(w, g)
            data.augments[0] = augment2
            w = reopen()
            expect("its augment changed", Column(frame(w, g)), "none", false); cases++
            data.augments[0] = augment

            // the item can no longer act (the hull mended): its info box without BUY
            touchIn(w, "repair-repair_one")
            frame(w, g)
            ship.health = ship.maxHealth
            w = reopen()
            expect("the repair at full hull", Column(frame(w, g)), "sold repair-repair_one", false); cases++
            ship.health = ship.maxHealth - 3

            // a page tab drops the item; the window opened again shows that page, nothing picked
            touchIn(w, "augment-${augment.name}")
            frame(w, g)
            w.secondBuyTab = true
            frame(w, g)
            w = reopen()
            c = Column(frame(w, g)); cases++
            if (!w.secondBuyTab) failures += "$tag reopened after the page tab: the first page"
            expect("after the page tab", c, "none", false)

            // another store (another beacon, a new store, a loaded game): nothing kept
            touchIn(w, "drone-", page2 = true)
            frame(w, g)
            val other = StoreData().apply {
                sections.addAll(data.sections); weapons.addAll(data.weapons); augments.addAll(data.augments)
                crew.addAll(data.crew); drones.addAll(data.drones)
            }
            val fresh = StoreWindow(state, ship, other) {}.also { it.placeIn(size.w, TouchMode.HUD_H) }
            c = Column(frame(fresh, g)); cases++
            if (fresh.secondBuyTab || c.first != "none") failures += "$tag another store: page 2 ${fresh.secondBuyTab}, ${c.first}"
            ship.health = ship.maxHealth
        }

        // the upgrades tab: UPGRADE under the description, centred on the boxes' width; the levels box 45 lower; at the
        // last level no box
        run {
            val window = ShipWindow(state, ship, ShipWindow.Tab.UPGRADES) {}
            window.placeIn(size.w, TouchMode.HUD_H)
            window.diagnosticRelayout(g)
            val upW = buttonWidth(state, "button_upgrade")
            fun open(b: ShipWindow.TouchUpgradeBox) = b.touchPrice.let { it != null && it != Int.MAX_VALUE }
            val box = window.diagnosticUpgradeBoxes.firstOrNull { it is ShipWindow.UpgradeButton && it.system != null && open(it) }
                ?: error("$tag: no system to upgrade")
            box.touchSelect()
            window.draw(g)
            val c = Column(window.diagnosticTouchColumn); cases++
            val anchor = window.position.x + 593
            val desc = judgeDesc("$tag upgrade", c, anchor + 7, window.position.y - 25 + 74, null, failures)
            if (desc != null) {
                val x = anchor + 79 + (desc.w + 18 - upW - 95) / 2
                judgeBox("$tag upgrade", c, desc, x, upW, 2, failures)
                val levels = c.rect("levels")
                if (levels == null || levels.y != desc.bottom + 12 + 45) failures += "$tag upgrade: the levels box at $levels, not 57 under the description"
            }
            // the selection follows the system over the boxes made again after each level
            var n = 0
            while (n++ < 40) {
                val selected = window.diagnosticUpgradeBoxes.firstOrNull { it.touchIsSelected } ?: break
                if (!open(selected)) break
                selected.touchBuy()
                window.draw(g)
                window.draw(g)
            }
            val selected = window.diagnosticUpgradeBoxes.firstOrNull { it.touchIsSelected }
            val last = Column(window.diagnosticTouchColumn); cases++
            if (selected == null || open(selected)) failures += "$tag upgrade: no last level after $n (price ${selected?.touchPrice}, scrap ${ship.scrap}, ${(selected as? ShipWindow.UpgradeButton)?.system?.blueprint?.name})"
            else if (last.rect("control") != null || last.rect("description") == null) failures += "$tag upgrade at the last level: ${last.lines.joinToString(" / ")}"
        }
        return "$tag $cases cases"
    }

    /** The desktop layout: the same items show their info boxes and no purchase box. */
    private fun desktop(state: InGameState, failures: MutableList<String>): String {
        TouchMode.enabled = false
        TouchMode.canvasW = TouchMode.HUD_W
        InfoStack.screenOverride = intArrayOf(1280, 720)
        val g = graphics
        val store = StoreWindow(state, state.player, StoreData()) {}
        store.placeIn(1280, 720)
        val weapon = pick<AbstractWeaponBlueprint>(state, "LASER_BURST_1")
        for (b in listOf<Any>(weapon, pick<AugmentBlueprint>(state, "SCRAP_COLLECTOR"), LivingCrewInfo(state, pick<CrewBlueprint>(state, "human"), "Name", 0))) {
            val c = Column(store.diagnosticInfo(g, b, false))
            if (c.rect("control") != null || c.rect("description") == null) failures += "desktop ${b.javaClass.simpleName}: ${c.lines.joinToString(" / ")}"
        }
        val c = Column(store.diagnosticInfo(g, weapon, true))
        if (c.rect("control") != null) failures += "desktop sell: a purchase box"
        // the touch layout's kept buy tab does not reach the desktop window
        val kept = StoreData().apply {
            sections += StoreData.Section.WEAPONS; sections += StoreData.Section.AUGMENTS
            sections += StoreData.Section.CREW; sections += StoreData.Section.DRONES
            touchMemory = StoreWindow.TouchMemory(true, 0, "resource-fuel", null, false)
        }
        val again = StoreWindow(state, state.player, kept) {}
        again.placeIn(1280, 720)
        val k = Column(again.diagnosticTouchColumn(g))
        if (again.secondBuyTab || k.first != "none") failures += "desktop: the kept buy tab applied (page 2 ${again.secondBuyTab}, ${k.first})"
        return "desktop: no purchase box"
    }

    /**
     * An item the ship cannot take, tapped on the touch layout: a weapon and a drone with every weapon, drone and cargo
     * box full, an augment the ship has (not stackable), an augment with every augment slot taken, a crew member with
     * the crew full, a system the ship has; under Hyperspace also a custom store's weapon. The box takes the finger: the
     * item is picked, its info box shows and BUY does not; the box keeps its off frame and its name and price are drawn
     * in the picked colour (StoreBox::OnRender: bActive && bHover || bSelected) while the finger is on it and after the
     * lift, and in the plain colour again once another item is picked. Nothing is bought, no scrap moves.
     *
     * A Hyperspace custom store at its purchase limit makes its boxes inactive instead (StoreComplete::OnLoop): such a
     * box shows its info box only while the finger is on it, is not picked, keeps the plain colour. The desktop layout
     * keeps the plain colour on an inactive box under the mouse.
     */
    private fun cannotTake(state: InGameState, failures: MutableList<String>): String {
        // the sweep's game (a second one would raise the run's memory peak): its ship's hold, augments and crew are
        // filled here, after every other case
        val ship = state.player
        val g = graphics
        // colours as (r,g,b) 0..255
        fun rgb(c: xyz.znix.xftl.rendering.Colour) = listOf(c.r, c.g, c.b).joinToString(",", "(", ")") { Math.round(it * 255).toString() }
        val picked = rgb(xyz.znix.xftl.Constants.STORE_BUY_HOVER)
        val plain = rgb(xyz.znix.xftl.Constants.SECTOR_CUTOUT_TEXT)
        fun colour(b: StoreWindow.BuyButton) = rgb(b.diagnosticTextColour)
        val left = xyz.znix.xftl.sys.Input.MOUSE_LEFT_BUTTON
        val weapon = pick<AbstractWeaponBlueprint>(state, "LASER_BURST_1")
        val drone = pick<DroneBlueprint>(state, "COMBAT_1")
        val race = pick<CrewBlueprint>(state, "human", "engi")
        val augNames = listOf("SCRAP_COLLECTOR", "AUTO_COOLDOWN", "SHIELD_RECHARGE", "DRONE_SPEED", "FLEET_DISTRACTION",
            "EXPLOSIVE_REPLICATOR", "ION_ARMOR", "STASIS_POD", "CREW_STIMS", "REPAIR_ARM", "WEAPON_PREIGNITE", "BACKUP_DNA")
        val augs = augNames.mapNotNull { state.blueprintManager.getOrNull(it) as? AugmentBlueprint }
        val single = augs.firstOrNull { !it.stackable } ?: error("no augment that does not stack")
        ship.scrap = 100_000
        ship.augments.clear()
        ship.cargoUpdated()
        var cases = 0

        fun store(fill: StoreData.() -> Unit) = StoreData().apply {
            fill()
            availableResources[Resource.MISSILES] = 3
        }
        fun open(data: StoreData, w: Int): StoreWindow =
            StoreWindow(state, ship, data) {}.also { it.placeIn(w, TouchMode.HUD_H); frame(it, g) }
        fun itemIn(store: StoreWindow, kind: String) = store.diagnosticBuyItems.firstOrNull { it.diagnosticKind.startsWith(kind) }

        TouchMode.enabled = true
        // a custom store at its purchase limit, with room for the weapon: inactive, its info only under the finger
        if (xyz.znix.xftl.hs.HS.active) for (size in sizes) {
            TouchMode.canvasW = size.w
            InfoStack.screenOverride = intArrayOf(size.w, TouchMode.HUD_H)
            val what = "${size.name} custom store at its purchase limit"
            val hs = xyz.znix.xftl.hs.ship.HsStoreState("R30_LIMIT")
            val page = xyz.znix.xftl.hs.ship.HsStores.Page()
            val section = xyz.znix.xftl.hs.ship.HsStores.Section(0, "")
            section.storeBoxes += arrayListOf(xyz.znix.xftl.hs.ship.HsStores.Box(0, weapon, null, null, weapon.cost))
            page.sections += section
            hs.pages += page
            hs.itemPurchaseLimit = 1
            hs.itemsPurchased = 1
            val w = open(StoreData().apply { this.hs = hs }, size.w)
            val item = itemIn(w, "weapon-")
            if (item == null) { failures += "$what: no weapon box (${w.diagnosticBuyItems.map { it.diagnosticKind }})"; continue }
            val scrap = ship.scrap
            val x = item.pos.x + 4
            val y = item.pos.y + 4
            w.mouseClick(left, x, y)
            w.updateUI(x, y)
            var c = Column(w.diagnosticTouchColumn(g)); cases++
            if (c.first != "held ${item.diagnosticKind}" || c.rect("control") != null || c.rect("description") == null)
                failures += "$what, the finger on the weapon: ${c.lines.joinToString(" / ")} (want its info box, nothing picked, no BUY)"
            if (colour(item) != plain) failures += "$what, the finger on the weapon: drawn in ${colour(item)}, not the plain $plain"
            w.mouseReleased(left, x, y)
            c = Column(frame(w, g)); cases++
            if (c.first != "none" || c.rect("description") != null || c.rect("control") != null)
                failures += "$what, the finger lifted: ${c.lines.joinToString(" / ")} (want nothing shown)"
            if (ship.scrap != scrap || weapon in ship.allCargo()) failures += "$what: the weapon bought (scrap ${ship.scrap} of $scrap)"
        }

        // every weapon, drone and cargo box full
        while (ship.addBlueprint(weapon, false)) Unit
        while (ship.addBlueprint(drone, false)) Unit
        val hold = ship.allCargo().map { it.name }
        if (!ship.cargoFull() || ship.hasOverflow()) failures += "the hold is not just full: $hold"

        fun case(what: String, w: StoreWindow, kind: String, other: String?) {
            val item = itemIn(w, kind)
            if (item == null) { failures += "$what: no $kind box (${w.diagnosticBuyItems.map { it.diagnosticKind }})"; return }
            if (!item.disabled) { failures += "$what: the box active"; return }
            if (colour(item) != plain) failures += "$what, not picked: drawn in ${colour(item)}, not the plain $plain"
            val scrap = ship.scrap
            val augments = ship.augments.map { it.name }
            val crew = state.playerCrew.size
            val x = item.pos.x + 4
            val y = item.pos.y + 4
            fun judge(when_: String, c: Column) {
                cases++
                if (c.first != "selected ${item.diagnosticKind}" || c.rect("control") != null || c.rect("description") == null)
                    failures += "$what, $when_: ${c.lines.joinToString(" / ")} (want it picked with its info box, no BUY)"
                if (colour(item) != picked) failures += "$what, $when_: drawn in ${colour(item)}, not the picked $picked"
                if (item.hovered || !item.disabled) failures += "$what, $when_: not its off frame (hovered ${item.hovered}, active ${!item.disabled})"
            }
            w.mouseClick(left, x, y)
            w.updateUI(x, y)
            judge("the finger on it", Column(w.diagnosticTouchColumn(g)))
            w.mouseReleased(left, x, y)
            judge("the finger lifted", Column(frame(w, g)))
            if (w.diagnosticTouchPressBuy()) failures += "$what: a BUY to press"
            frame(w, g)
            if (other != null) {
                val next = itemIn(w, other)
                if (next == null) failures += "$what: no $other box"
                else {
                    w.mouseClick(left, next.pos.x + 4, next.pos.y + 4)
                    w.mouseReleased(left, next.pos.x + 4, next.pos.y + 4)
                    val c = Column(frame(w, g)); cases++
                    if (c.first != "selected ${next.diagnosticKind}") failures += "$what, then $other touched: ${c.first}"
                    if (colour(item) != plain) failures += "$what, then $other touched: still drawn in ${colour(item)}"
                }
            }
            if (ship.scrap != scrap || ship.allCargo().map { it.name } != hold || ship.hasOverflow() || ship.augments.map { it.name } != augments ||
                state.playerCrew.size != crew)
                failures += "$what: bought (scrap ${ship.scrap} of $scrap, hold ${ship.allCargo().map { it.name }}, augments ${ship.augments.map { it.name }}, crew ${state.playerCrew.size} of $crew)"
        }

        val owned = ship.systems.firstOrNull { s -> ship.systemSlots.any { it.system == s.blueprint } }?.blueprint
        if (owned == null) failures += "no system of the ship with its slot"
        for (size in listOf(sizes.first(), sizes.last())) {
            TouchMode.canvasW = size.w
            InfoStack.screenOverride = intArrayOf(size.w, TouchMode.HUD_H)
            val tag = size.name
            ship.augments.clear()
            ship.cargoUpdated()
            case("$tag weapon with the hold full", open(store {
                sections += StoreData.Section.WEAPONS; weapons += weapon; weapons += null; weapons += null
            }, size.w), "weapon-", "resource-missiles")
            case("$tag drone with the hold full", open(store {
                sections += StoreData.Section.DRONES; drones += drone; drones += null; drones += null
            }, size.w), "drone-", "resource-missiles")
            if (owned != null) case("$tag system the ship has", open(store {
                sections += StoreData.Section.SYSTEMS; systems += owned; systems += null; systems += null
                systemVariants += -1; systemVariants += -1; systemVariants += -1
            }, size.w), "system-", "resource-missiles")

            ship.addBlueprint(single, true)
            case("$tag augment the ship has", open(store {
                sections += StoreData.Section.AUGMENTS; augments += single; augments += null; augments += null
            }, size.w), "augment-${single.name}", "resource-missiles")
            for (aug in augs.filter { it !== single }) if (ship.augments.size < ship.augmentSlotCount) ship.addBlueprint(aug, true)
            val forSale = augs.firstOrNull { it !in ship.augments }
            if (forSale == null || ship.augments.size != ship.augmentSlotCount) failures += "$tag: the augment slots are not just full (${ship.augments.size} of ${ship.augmentSlotCount})"
            else case("$tag augment with every slot taken", open(store {
                sections += StoreData.Section.AUGMENTS; augments += forSale; augments += null; augments += null
            }, size.w), "augment-${forSale.name}", "resource-missiles")

            var n = 0
            fun crewFull() = if (xyz.znix.xftl.hs.HS.active) !xyz.znix.xftl.hs.ship.HsShipState.canFitCrew(ship, state.playerCrew.size, race.name)
                else state.isPlayerCrewFull
            while (!crewFull() && n++ < 40) ship.addCrewMember(LivingCrewInfo(state, race, "Crew$n", 0), false)
            if (!crewFull()) failures += "$tag: the crew is not full after $n"
            else case("$tag crew member with the crew full", open(store {
                sections += StoreData.Section.CREW; crew += LivingCrewInfo(state, race, "Name", 0); crew += null; crew += null
            }, size.w), "crew-", "resource-missiles")

            if (xyz.znix.xftl.hs.HS.active) {
                val hs = xyz.znix.xftl.hs.ship.HsStoreState("R30_FULL")
                val page = xyz.znix.xftl.hs.ship.HsStores.Page()
                val section = xyz.znix.xftl.hs.ship.HsStores.Section(0, "")
                section.storeBoxes += arrayListOf(xyz.znix.xftl.hs.ship.HsStores.Box(0, weapon, null, null, weapon.cost))
                page.sections += section
                hs.pages += page
                case("$tag custom store weapon with the hold full", open(StoreData().apply { this.hs = hs }, size.w), "weapon-", null)
            }
        }

        // the desktop layout: an inactive box under the mouse keeps the plain colour
        TouchMode.enabled = false
        TouchMode.canvasW = TouchMode.HUD_W
        InfoStack.screenOverride = intArrayOf(1280, 720)
        val desk = StoreWindow(state, ship, store {
            sections += StoreData.Section.WEAPONS; weapons += weapon; weapons += null; weapons += null
        }) {}
        desk.placeIn(1280, 720)
        desk.draw(g)
        val box = itemIn(desk, "weapon-")
        if (box == null) failures += "desktop: no weapon box"
        else {
            desk.updateUI(box.pos.x + 4, box.pos.y + 4)
            desk.draw(g)
            cases++
            if (!box.disabled || !box.rawHovered || colour(box) != plain)
                failures += "desktop weapon with the hold full under the mouse: active ${!box.disabled}, under the mouse ${box.rawHovered}, drawn in ${colour(box)}"
            desk.updateUI(-1, -1)
        }
        return "cannot take: $cases cases"
    }
}
