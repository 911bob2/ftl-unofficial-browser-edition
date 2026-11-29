package ftl.android.app

import ftl.android.app.game.ScreenFit
import ftl.android.app.game.ScreenFit.Layout
import ftl.android.app.game.ScreenFit.Mode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.game.HudArranger
import xyz.znix.xftl.game.HudLayout
import xyz.znix.xftl.game.HudLayout.Group
import xyz.znix.xftl.game.HudLayout.Place
import xyz.znix.xftl.game.HudLayoutText
import xyz.znix.xftl.game.TouchMode
import xyz.znix.xftl.game.TouchRouter

/** Settings > Screen > Layout (docs/HUD_LAYOUT.md): the screen's shape, the groups' places, the arranger's rules. */
class HudLayoutTest {
    @After fun clear() = HudLayout.reset()

    private fun frame(w: Int, mode: HudLayout.Mode, places: Map<Group, Place> = emptyMap()) {
        HudLayout.mode = mode
        HudLayout.places = places
        HudLayout.beginFrame(true, w, TouchMode.HUD_H, false)
    }

    @Test fun originalKeepsTheScreenFitShapeAndWideTakesTheWholeScreen() {
        // a 20:9 phone: Original's 16:9 picture with borders, Wide's whole screen
        assertEquals(1365, ScreenFit().canvasWidth(2400, 1080))
        assertEquals(1707, ScreenFit(layout = Layout.WIDE).canvasWidth(2400, 1080))
        assertEquals(2400 to 1080, ScreenFit(layout = Layout.WIDE).viewSize(2400, 1080))
        // the S23 Ultra (3088 x 1440, 19.3:9) and a tablet
        assertEquals(1647, ScreenFit(layout = Layout.CUSTOM).canvasWidth(3088, 1440))
        assertEquals(1024, ScreenFit(layout = Layout.WIDE).canvasWidth(2048, 1536))
        // Stretch belongs to Original's picture: Wide draws the screen's own shape, no stretching
        assertTrue(ScreenFit(Mode.STRETCH).stretched)
        assertFalse(ScreenFit(Mode.STRETCH, layout = Layout.WIDE).stretched)
        // narrower than 4:3 keeps 4:3 with borders; wider than 2.5:1 keeps 2.5:1
        assertEquals(4.0 / 3.0, ScreenFit.wholeScreen(1000, 1000), 1e-9)
        assertEquals(ScreenFit.WIDEST, ScreenFit.wholeScreen(3200, 1000), 1e-9)
    }

    @Test fun addedElementsMoveWithTheirGroupAndOnlyTheHudsOwnWidenIt() {
        frame(1707, HudLayout.Mode.WIDE)
        val was = HudLayout.baseExtent(Group.STATUS).copyOf()
        // a piece the touch HUD carries for a mod, beside the status bar: the group's box takes it in
        HudLayout.member("mod", Group.STATUS, was[0] + was[2], 10, was[0] + was[2] + 40, 50)
        // a script's drawing whose image margin reaches past the bar (it goes by its middle): drawn with it, no wider box
        HudLayout.member("mod", Group.STATUS, 100, was[1] + was[3] - 20, 140, was[1] + was[3] + 4, false)
        // a button whose frame reaches a row below the bar, its middle on the bar: no wider box either
        HudLayout.member("event", Group.STATUS, 300, was[1] + was[3] - 40, 340, was[1] + was[3] + 1)
        HudLayout.endFrame()
        val grown = HudLayout.baseExtent(Group.STATUS)
        assertEquals(was[0] + was[2] + 40, grown[0] + grown[2])
        assertEquals(was[1] + was[3], grown[1] + grown[3])
        // each is drawn with the group's shift
        val g = HudLayout.placed(Group.STATUS)
        val beside = HudLayout.placedMember(HudLayout.members[0])
        assertEquals(g[0] + g[2] - 40, beside[0])
        assertEquals(40, beside[2])
        val margin = HudLayout.placedMember(HudLayout.members[1])
        assertEquals(g[1] + g[3] - 20, margin[1])
        assertEquals(3, HudLayout.members.size)
        assertTrue(HudLayout.members[0].grows)
        assertFalse(HudLayout.members[1].grows)
        assertFalse(HudLayout.members[2].grows)
    }

    @Test fun originalMovesNothingOnAnyShape() {
        for (w in listOf(1024, 1365, 1647, 1707, 1920)) {
            frame(w, HudLayout.Mode.ORIGINAL)
            for (g in Group.entries) assertEquals(0 to 0, HudLayout.dx(g) to HudLayout.dy(g))
            assertEquals(0, HudLayout.shipShiftX(true))
        }
    }

    @Test fun wideSendsTheGroupsToTheEdgesAndTheShipsApart() {
        frame(1707, HudLayout.Mode.WIDE)
        val blockX = (1707 - 1024) / 2
        assertEquals(-blockX, HudLayout.dx(Group.STATUS))
        assertEquals(-blockX, HudLayout.dx(Group.CREW))
        assertEquals(-blockX, HudLayout.dx(Group.SYSTEMS))
        assertEquals(1707 - 1024 - blockX, HudLayout.dx(Group.ENEMY))
        assertEquals(1707 - 1024 - blockX, HudLayout.dx(Group.OPTIONS))
        assertEquals(1707 - 1024 - blockX, HudLayout.dx(Group.PAUSE))
        // the crew list at the left edge, the target box at the right: the ship keeps the middle between them
        assertEquals(0, HudLayout.placed(Group.CREW)[0])
        val enemy = HudLayout.placed(Group.ENEMY)
        assertEquals(1707, enemy[0] + enemy[2] + (1024 - 571 - 432))
        assertEquals(0, HudLayout.shipShiftX(true))
        // a 16:9 desktop frame is the original's: Wide moves nothing there
        HudLayout.beginFrame(false, 1280, 720, false)
        for (g in HudLayout.groups()) assertEquals(0 to 0, HudLayout.dx(g) to HudLayout.dy(g))
        assertEquals(0, HudLayout.shipShiftX(true))
        // a 21:9 desktop frame: the target box is at the right edge by itself, the ship moves to the room's middle
        HudLayout.beginFrame(false, 1680, 720, false)
        assertEquals(1680, HudLayout.placed(Group.ENEMY).let { it[0] + it[2] })
        assertEquals(200, HudLayout.shipShiftX(true))
        // a 4:3 desktop frame (1280 x 960): the target box and the ship in the middle of the height
        HudLayout.beginFrame(false, 1280, 960, false)
        assertEquals(120, HudLayout.dy(Group.ENEMY))
        assertEquals(120, HudLayout.shipShiftY())
        assertEquals(960, HudLayout.placed(Group.SYSTEMS).let { it[1] + it[3] })
    }

    @Test fun safeInsetsKeepTheGroupsClearOfTheCutout() {
        HudLayout.safeLeft = 40
        HudLayout.safeRight = 30
        frame(1707, HudLayout.Mode.WIDE)
        assertEquals(40, HudLayout.placed(Group.CREW)[0])
        assertEquals(1707 - 30, HudLayout.placed(Group.PAUSE).let { it[0] + it[2] })
    }

    @Test fun customPlacesFollowTheirCornerOnEveryShape() {
        val places = mapOf(Group.STATUS to Place(0.5f, 0f, 0, 0), Group.ENEMY to Place(1f, 0f, -10, 72))
        for (w in listOf(1365, 1707, 1920)) {
            frame(w, HudLayout.Mode.CUSTOM, places)
            val st = HudLayout.placed(Group.STATUS)
            assertTrue("$w: ${st[0]}", kotlin.math.abs(w / 2 - (st[0] + st[2] / 2)) <= 1)
            val e = HudLayout.placed(Group.ENEMY)
            assertEquals(w - 10, e[0] + e[2])
            assertEquals(72, e[1])
            // a group without a place stands where Wide puts it
            assertEquals(0, HudLayout.placed(Group.CREW)[0])
        }
    }

    @Test fun placeForPicksTheNearestCornerAndRectForGoesBack() {
        frame(1707, HudLayout.Mode.CUSTOM)
        for ((x, y) in listOf(0 to 0, 800 to 0, 1400 to 300, 30 to 600, 700 to 700)) {
            val p = HudLayout.placeFor(x, y, 200, 60)
            val r = HudLayout.rectFor(p, 200, 60)
            assertEquals(x to y, r[0] to r[1])
        }
        assertEquals(0f to 0f, HudLayout.placeFor(10, 10, 200, 60).let { it.ax to it.ay })
        assertEquals(1f to 1f, HudLayout.placeFor(1500, 700, 200, 60).let { it.ax to it.ay })
        assertEquals(0.5f to 0f, HudLayout.placeFor(750, 5, 200, 60).let { it.ax to it.ay })
    }

    @Test fun placesSurviveTheirTextAndBadTextIsLeftOut() {
        val places = mapOf(Group.STATUS to Place(0.5f, 0f, 3, -4), Group.PAUSE to Place(1f, 1f, 0, 0))
        val text = HudLayout.serialize(places)
        assertEquals("status:0.5,0,3,-4;pause:1,1,0,0", text)
        assertEquals(places, HudLayout.parse(text))
        assertEquals(mapOf(Group.CREW to Place(0f, 0.5f, 1, 2)),
            HudLayout.parse("crew:0,0.5,1,2;nope:0,0,0,0;status:0.3,0,0,0;systems:0,0,99999,0;enemy:1,1,x,0;;"))
        assertEquals(emptyMap<Group, Place>(), HudLayout.parse(null))
    }

    @Test fun snapTakesTheNearestEdgeOrMiddleWithinTwelve() {
        val hit = ArrayList<Int>()
        assertEquals(100, HudLayout.snap(105, 50, listOf(100), hit))
        assertEquals(listOf(100), hit)
        assertEquals(75, HudLayout.snap(80, 50, listOf(100), ArrayList()))  // the middle
        assertEquals(50, HudLayout.snap(55, 50, listOf(100), ArrayList()))  // the far edge
        assertEquals(200, HudLayout.snap(200, 50, listOf(100), ArrayList()))  // too far
    }

    @Test fun theArrangerDragsSnapsKeepsAndCancels() {
        TouchMode.enabled = true
        TouchMode.canvasW = 1707
        var saved: String? = null
        HudLayout.onSaved = { saved = it }
        HudLayout.mode = HudLayout.Mode.CUSTOM
        HudLayout.beginFrame(true, 1707, 768, false)
        HudLayout.editor.open()
        HudLayout.beginFrame(true, 1707, 768, false)
        val crew = HudLayout.placed(Group.CREW)
        val x = crew[0] + crew[2] / 2
        val y = crew[1] + crew[3] / 2
        // down to 5 px below the screen's middle line: it snaps onto the line
        val dy = 768 / 2 + 5 - y
        HudArranger.touch(TouchRouter.DOWN, x, y)
        HudArranger.touch(TouchRouter.MOVE, x + 300, y + dy)
        HudLayout.beginFrame(true, 1707, 768, false)
        HudArranger.touch(TouchRouter.UP, x + 300, y + dy)
        val moved = HudLayout.placed(Group.CREW)
        assertEquals(768 / 2, moved[1] + moved[3] / 2)
        assertTrue("${moved[0]}", kotlin.math.abs(crew[0] + 300 - moved[0]) <= HudLayout.SNAP)
        val done = HudArranger.button(2)
        HudArranger.touch(TouchRouter.DOWN, done[0] + 5, done[1] + 5)
        HudArranger.touch(TouchRouter.UP, done[0] + 5, done[1] + 5)
        assertFalse(HudLayout.editor.isOpen)
        assertEquals(HudLayout.places, HudLayout.parse(saved))
        // Cancel drops a move
        HudLayout.editor.open()
        HudLayout.beginFrame(true, 1707, 768, false)
        val st = HudLayout.placed(Group.STATUS)
        HudArranger.touch(TouchRouter.DOWN, st[0] + 10, st[1] + 10)
        HudArranger.touch(TouchRouter.MOVE, st[0] + 10, st[1] + 300)
        HudArranger.touch(TouchRouter.UP, st[0] + 10, st[1] + 300)
        HudArranger.cancel()
        HudLayout.beginFrame(true, 1707, 768, false)
        assertEquals(st[1], HudLayout.placed(Group.STATUS)[1])
        TouchMode.enabled = false
    }

    @Test fun thePreviewDrawsWhatTheGameWould() {
        val wide = HudLayout.preview(true, 1707, 768, HudLayout.Mode.WIDE, emptyMap())
        assertEquals(0, wide.getValue(Group.CREW)[0])
        assertEquals(1707, wide.getValue(Group.PAUSE).let { it[0] + it[2] })
        val original = HudLayout.preview(true, 1707, 768, HudLayout.Mode.ORIGINAL, emptyMap())
        assertEquals((1707 - 1024) / 2, original.getValue(Group.CREW)[0])
    }

    @Test fun theArrangerSpeaksEveryGameLanguage() {
        for (lang in listOf("en", "de", "es", "fr", "it", "pl", "pt", "ru", "ja", "zh-Hans")) {
            val t = HudLayoutText.forLanguage(lang)
            for (g in Group.entries) assertTrue("$lang ${g.id}", t.group(g).isNotBlank())
            assertTrue(lang, t.title.isNotBlank() && t.done.isNotBlank() && t.cancel.isNotBlank() && t.reset.isNotBlank())
        }
        assertEquals(HudLayoutText.forLanguage("en").title, HudLayoutText.forLanguage("xx").title)
        assertEquals("完成", HudLayoutText.forLanguage("zh-Hans").done)
    }

    /** The arranger's bar is its title and three buttons: no line to read between them, and the buttons inside it. */
    @Test fun theArrangersBarIsATitleAndThreeButtons() {
        frame(1707, HudLayout.Mode.CUSTOM)
        val bar = HudArranger.bar()
        assertTrue("the bar is no taller than the title and a row of buttons: ${bar[3]}", bar[3] <= 80)
        for (i in 0..2) {
            val b = HudArranger.button(i)
            assertTrue("button $i inside the bar", b[0] >= bar[0] && b[1] >= bar[1] + 26 && b[0] + b[2] <= bar[0] + bar[2] && b[1] + b[3] <= bar[1] + bar[3])
        }
    }
}
