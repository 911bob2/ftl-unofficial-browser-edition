package ftl.android.app

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.znix.xftl.game.TouchDrawer

/** The touch layout's info drawers: where a finger reaches them, how they slide and how their panel is cut. */
class TouchDrawerTest {
    private fun drawer(mirrored: Boolean = false, textW: Int = 80, textH: Int = 40) = TouchDrawer(mirrored).apply {
        x = 100
        y = 200
        size(textW, textH)
        place()
    }

    private fun TouchDrawer.openFully() {
        assertTrue(down(110, 200))
        repeat(20) { update(1 / 60f) }
    }

    @Test
    fun tabReachStaysBesideTheBox() {
        val d = drawer()
        assertTrue(d.inTab(89, 200))
        assertFalse(d.inTab(88, 200))
        assertTrue(d.inTab(124, 200))
        assertFalse(d.inTab(125, 200))
        assertTrue(d.inTab(110, 161))
        assertFalse(d.inTab(110, 160))
        assertTrue(d.inTab(110, 240))
        assertFalse(d.inTab(110, 241))
        d.openFully()
        assertEquals(d.w, d.open)
        // The tab does not ride out with the panel.
        assertTrue(d.inTab(89, 200))
        assertFalse(d.inTab(125, 200))

        val m = drawer(mirrored = true)
        assertTrue(m.inTab(64, 200))
        assertFalse(m.inTab(63, 200))
        assertTrue(m.inTab(111, 200))
        assertFalse(m.inTab(112, 200))
    }

    @Test
    fun tabMiddleCanSitBelowThePanels() {
        val d = drawer()
        d.tabDy = 4
        d.place()
        assertTrue(d.inTab(110, 165))
        assertFalse(d.inTab(110, 164))
        assertTrue(d.inTab(110, 244))
        assertFalse(d.inTab(110, 245))
    }

    @Test
    fun panelReachIsInsideItsEdges() {
        val d = drawer()
        assertEquals(100, d.w)
        assertEquals(64, d.h)
        d.openFully()
        assertTrue(d.inBody(101, 169))
        assertFalse(d.inBody(100, 169))
        assertFalse(d.inBody(101, 168))
        assertTrue(d.inBody(199, 231))
        assertFalse(d.inBody(200, 231))
        assertFalse(d.inBody(199, 232))

        val m = drawer(mirrored = true)
        assertTrue(m.down(90, 200))
        repeat(20) { m.update(1 / 60f) }
        assertTrue(m.inBody(1, 169))
        assertFalse(m.inBody(0, 169))
        assertTrue(m.inBody(99, 169))
        assertFalse(m.inBody(100, 169))
    }

    @Test
    fun slidesInWholePixelSteps() {
        val d = drawer(textW = 180)
        assertTrue(d.down(110, 200))
        val seen = ArrayList<Int>()
        while (d.animating) {
            d.update(1 / 60f)
            seen += d.open
        }
        assertEquals(listOf(41, 82, 123, 164, 200), seen)
        d.close(instant = false)
        seen.clear()
        while (d.animating) {
            d.update(1 / 60f)
            seen += d.open
        }
        assertEquals(listOf(159, 118, 77, 36, 0), seen)
    }

    @Test
    fun openPanelDoesNotFollowTheFingerButAFlickShutsIt() {
        val d = drawer()
        d.openFully()
        assertTrue(d.down(150, 200))
        d.move(145, 150)
        assertEquals(95, d.open)
        d.update(1 / 60f)
        assertEquals(100, d.open)
        d.move(142, 150)
        assertEquals(-8, d.lastDelta)
        d.up()
        assertFalse(d.isOpen)
        assertTrue(d.animating)

        // A short pull back stays open.
        val e = drawer()
        e.openFully()
        assertTrue(e.down(150, 200))
        e.move(145, 150)
        e.update(1 / 60f)
        e.up()
        assertTrue(e.isOpen)
    }

    @Test
    fun handedOverDragFollowsTheFingerAndSettlesByTenths() {
        val d = drawer()
        assertTrue(d.beginDrag(110, 90))
        d.move(115, 90)
        assertEquals(5, d.open)
        d.move(118, 90)
        assertEquals(3, d.lastDelta)
        d.up()
        assertFalse(d.isOpen)

        val e = drawer()
        e.beginDrag(110, 90)
        e.move(117, 90)
        e.move(120, 90)
        assertEquals(10, e.open)
        e.up()
        assertTrue(e.isOpen)

        val f = drawer()
        f.beginDrag(110, 90)
        f.move(116, 90)
        assertEquals(6, f.lastDelta)
        f.up()
        assertTrue(f.isOpen)

        // An open drawer does not take a drag over.
        val g = drawer()
        g.openFully()
        assertFalse(g.beginDrag(110, 90))
    }

    @Test
    fun mirroredHandOverStartsTwiceAsFarOut() {
        val d = drawer(mirrored = true)
        assertTrue(d.beginDrag(90, 110))
        d.move(90, 110)
        assertEquals(40, d.open)
    }

    @Test
    fun tapOnTheClosedTabOpensItAndTheFingerDoesNothingMore() {
        val d = drawer()
        assertTrue(d.down(110, 200))
        assertTrue(d.tapped)
        assertTrue(d.isOpen)
        d.move(60, 110)
        assertEquals(0, d.open)
        d.up()
        assertTrue(d.isOpen)

        // On the open tab a finger slides it instead, and a still finger leaves it open.
        d.openFully()
        assertTrue(d.down(110, 200))
        assertFalse(d.tapped)
        d.up()
        assertTrue(d.isOpen)

        // Away from the tab and the panel the finger is not the drawer's.
        assertFalse(drawer().down(300, 200))
    }

    @Test
    fun shutsSlidingOrAtOnce() {
        val d = drawer()
        d.openFully()
        d.close(instant = false)
        assertFalse(d.isOpen)
        assertTrue(d.animating)
        assertEquals(100, d.open)
        val e = drawer()
        e.openFully()
        e.close(instant = true)
        assertFalse(e.isOpen)
        assertFalse(e.animating)
        assertEquals(0, e.open)
    }

    @Test
    fun panelBorderIsCutFlatOnTheTabSide() {
        val right = TouchDrawer.borderPieces(false, 106, 76, 34, 34)
        assertEquals(6, right.size)
        assertArrayEquals(floatArrayOf(0f, 0f, 90f, 16f, 16f, 0f, 18f, 16f), right[0], 0f)
        assertArrayEquals(floatArrayOf(90f, 0f, 16f, 16f, 18f, 0f, 34f, 16f), right[1], 0f)
        assertArrayEquals(floatArrayOf(0f, 16f, 90f, 44f, 16f, 16f, 18f, 18f), right[2], 0f)
        assertArrayEquals(floatArrayOf(90f, 60f, 16f, 16f, 18f, 18f, 34f, 34f), right[5], 0f)
        val left = TouchDrawer.borderPieces(true, 106, 76, 34, 34)
        assertArrayEquals(floatArrayOf(0f, 0f, 16f, 16f, 0f, 0f, 16f, 16f), left[0], 0f)
        assertArrayEquals(floatArrayOf(16f, 0f, 90f, 16f, 16f, 0f, 18f, 16f), left[1], 0f)
        assertArrayEquals(floatArrayOf(16f, 60f, 90f, 16f, 16f, 18f, 18f, 34f), left[5], 0f)
    }

    @Test
    fun textPlace() {
        assertEquals(10, TouchDrawer.textX(false))
        assertEquals(18, TouchDrawer.textX(true))
        assertEquals(12, TouchDrawer.TEXT_TOP)
        assertEquals(250, TouchDrawer.TEXT_WIDTH)
    }

    @Test
    fun slotPanelStaysWithinTheColumn() {
        assertEquals(38, TouchDrawer.slotToTop(3, 4))
        assertEquals(302, TouchDrawer.slotToTop(0, 4))
        assertEquals(74, TouchDrawer.slotPanelDrop(224, 38))
        assertEquals(0, TouchDrawer.slotPanelDrop(224, 302))
        assertEquals(0, TouchDrawer.slotPanelDrop(76, 38))
    }
}
