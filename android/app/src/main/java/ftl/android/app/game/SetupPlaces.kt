package ftl.android.app.game

/**
 * Custom's arrangement of the flight controls (HudLayout.serialize) per mod setup (docs/HUD_LAYOUT.md, "Per setup"): every
 * save of a setup (vanilla, Hyperspace, Multiverse, any other mod list; ftl.saves.Setup.key) shares one arrangement on this
 * device, as each setup has its own HUD elements. A setup without one stands where Wide puts the controls.
 *
 * Kept in the "screen" preferences as `places@<setup key>`. The one arrangement kept before (`places`, the setup it was
 * made in not recorded) becomes the arrangement of every setup this device has saves for at the first start after the
 * update ([migrate]); setups added later start from Wide.
 */
class SetupPlaces(private val kv: Store) {
    /** The preferences, or a map in the tests. */
    interface Store {
        fun get(key: String): String?
        fun put(key: String, value: String)
        fun remove(key: String)
    }

    fun places(setup: String): String = kv.get(KEY + setup) ?: ""

    /** Done in the arranger keeps [places] for [setup]; "" (Reset) clears it. */
    fun save(setup: String, places: String) = kv.put(KEY + setup, places)

    /** The arrangement kept before setups were kept apart, or null. */
    fun legacy(): String? = kv.get(LEGACY)

    /**
     * Moves the arrangement kept before ([legacy]) to each of [known] (the setups of this device's saves and the one
     * starting) that has none of its own. Answers the setups it went to, or null when there was none to move.
     */
    fun migrate(known: Collection<String>): List<String>? {
        val old = kv.get(LEGACY) ?: return null
        val to = if (old.isEmpty()) emptyList() else known.distinct().filter { kv.get(KEY + it) == null }
        for (k in to) kv.put(KEY + k, old)
        kv.put(MIGRATED, to.joinToString(","))
        kv.remove(LEGACY)
        return to
    }

    companion object {
        const val KEY = "places@"
        const val LEGACY = "places"
        const val MIGRATED = "placesMovedTo"
    }
}
