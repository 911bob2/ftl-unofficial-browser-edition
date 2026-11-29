package ftl.android.app

import ftl.android.app.game.SetupPlaces
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Custom's arrangement per mod setup (docs/HUD_LAYOUT.md, "Per setup"). */
class SetupPlacesTest {
    private class Map : SetupPlaces.Store {
        val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String) { m[key] = value }
        override fun remove(key: String) { m.remove(key) }
    }

    private val mv = "c0ffee" + "0".repeat(58)

    @Test fun eachSetupKeepsItsOwnArrangement() {
        val p = SetupPlaces(Map())
        p.save("vanilla", "crew:0,0.5,0,0")
        p.save(mv, "status:0.5,0,0,0")
        assertEquals("crew:0,0.5,0,0", p.places("vanilla"))
        assertEquals("status:0.5,0,0,0", p.places(mv))
        // switching back and forth keeps both
        p.save("vanilla", "crew:0,1,0,-4")
        assertEquals("status:0.5,0,0,0", p.places(mv))
        assertEquals("crew:0,1,0,-4", p.places("vanilla"))
    }

    @Test fun aNewSetupStartsFromWide() {
        val p = SetupPlaces(Map())
        p.save("vanilla", "crew:0,0.5,0,0")
        assertEquals("", p.places("hyperspace-only"))
    }

    @Test fun backToWideClearsOnlyThatSetup() {
        val p = SetupPlaces(Map())
        p.save("vanilla", "crew:0,0.5,0,0")
        p.save(mv, "status:0.5,0,0,0")
        p.save(mv, "")
        assertEquals("", p.places(mv))
        assertEquals("crew:0,0.5,0,0", p.places("vanilla"))
    }

    @Test fun theOldArrangementGoesToEverySetupOfThisDevice() {
        val kv = Map()
        kv.put(SetupPlaces.LEGACY, "crew:0,0.5,0,0")
        val p = SetupPlaces(kv)
        p.save(mv, "status:0.5,0,0,0")
        val to = p.migrate(listOf("vanilla", mv, "vanilla", "hs"))
        // the setups without their own get it; Multiverse keeps its own; the old key is gone
        assertEquals(listOf("vanilla", "hs"), to)
        assertEquals("crew:0,0.5,0,0", p.places("vanilla"))
        assertEquals("crew:0,0.5,0,0", p.places("hs"))
        assertEquals("status:0.5,0,0,0", p.places(mv))
        assertNull(p.legacy())
        assertEquals("vanilla,hs", kv.get(SetupPlaces.MIGRATED))
        // once: a setup added later starts from Wide
        assertNull(p.migrate(listOf("later")))
        assertEquals("", p.places("later"))
    }

    @Test fun noOldArrangementMovesNothing() {
        val kv = Map()
        val p = SetupPlaces(kv)
        assertNull(p.migrate(listOf("vanilla")))
        kv.put(SetupPlaces.LEGACY, "")
        assertEquals(emptyList<String>(), p.migrate(listOf("vanilla")))
        assertEquals("", p.places("vanilla"))
        assertNull(p.legacy())
    }
}
