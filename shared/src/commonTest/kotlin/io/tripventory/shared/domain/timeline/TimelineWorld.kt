package io.tripventory.shared.domain.timeline

/**
 * An invented flat world for the tests: countries are columns of ten degrees between 30 and 60 north, except for a strait
 * between 30 and 32 east. Nothing here depends on the real map, so a change of the map cannot hide a broken rule.
 */
internal object TimelineWorld : TimelineAtlas {
    private fun place(id: String, kind: TimelinePlaceKind, country: String, vararg at: Double) = TimelinePlace(id, kind, listOf(country), DoubleArray(at.size / 2) { at[it * 2] }, DoubleArray(at.size / 2) { at[it * 2 + 1] })
    val places = listOf(
        place("g1", TimelinePlaceKind.CITY, "AAA", 45.0, 5.0), place("g2", TimelinePlaceKind.CITY, "BBB", 45.0, 15.0), place("g3", TimelinePlaceKind.CITY, "CCC", 45.0, 25.0), place("g4", TimelinePlaceKind.CITY, "DDD", 45.0, 35.0),
        place("g5", TimelinePlaceKind.CITY, "BBB", 47.0, 16.0),
        // A serial entry, and two that stand side by side.
        place("u1", TimelinePlaceKind.UNESCO, "BBB", 47.3, 16.3, 47.6, 16.6), place("u2", TimelinePlaceKind.UNESCO, "CCC", 46.0, 26.0), place("u3", TimelinePlaceKind.UNESCO, "CCC", 46.002, 26.0),
        place("i1", TimelinePlaceKind.ISLAND, "DDD", 40.0, 38.0),
    )
    private val index = TimelinePlaceIndex(places)
    override val version = "test"
    override fun country(lat: Double, lon: Double): TimelineCountryHit? {
        if (lat !in 30.0..60.0 || lon !in 0.0..60.0 || water(lat, lon)) return null
        val edge = minOf(lon.mod(10.0), 10 - lon.mod(10.0)) * 78
        return TimelineCountryHit(listOf("AAA", "BBB", "CCC", "DDD", "EEE", "FFF")[(lon / 10).toInt().coerceAtMost(5)], edge > 3)
    }
    // Synthetic world has exact longitude strips. Crossing a hidden strip's
    // longitude is conservatively forbidden even outside its latitude range.
    override fun certifiesCountryAvoidance(aLat: Double, aLon: Double, bLat: Double, bLon: Double, hidden: Set<String>): Boolean {
        if (hidden.isEmpty()) return true
        if (kotlin.math.abs(aLon - bLon) >= 180) return false
        val keys = listOf("AAA", "BBB", "CCC", "DDD", "EEE", "FFF")
        return hidden.all { key ->
            val i = keys.indexOf(key)
            i >= 0 && (maxOf(aLon, bLon) < i * 10 || minOf(aLon, bLon) > (i + 1) * 10)
        }
    }
    override fun shore(lat: Double, lon: Double): Int? = if (water(lat, lon)) null else if (lat in 39.8..40.2 && lon in 37.8..38.2) 3 else if (lon < 30) 1 else 2
    override fun water(lat: Double, lon: Double) = lon in 30.0..32.0
    override fun near(lat: Double, lon: Double, kind: TimelinePlaceKind) = index.near(lat, lon, kind)
    override fun place(id: String) = index.place(id)
    private val towns = TimelineTowns(places.filter { it.kind == TimelinePlaceKind.CITY }.map { TimelineTown(it.id, it.lat, it.lon, 200_000) })
    override fun towns() = towns
    override fun islands() = places.filter { it.kind == TimelinePlaceKind.ISLAND }

    val home = 45.03 to 5.03
    val work = 45.06 to 5.01
    fun at(month: Int, day: Int, hour: Int = 12, minute: Int = 0) = TimelineSynthetic.at(2026, month, day, hour, minute)
    /** Ordinary weeks in the first country. */
    fun TimelineSynthetic.routine(weeks: Int = 8) = repeat(weeks) { w -> for (d in 0..3) {
        val t = at(1, 5) + (w * 7 + d) * TimelineMoment.DAY
        visit(t - 16 * 3600, 600, home.first, home.second, "INFERRED_HOME"); visit(t - 4 * 3600, 480, work.first, work.second, "INFERRED_WORK")
    } }
    /** Home again. The last place of a file is where someone may be now, so the film leaves it alone. */
    fun TimelineSynthetic.back(month: Int = 11) { visit(at(month, 20), 900, home.first, home.second, "INFERRED_HOME"); visit(at(month, 21), 900, home.first, home.second, "INFERRED_HOME") }
    fun film(facts: TimelineFacts, length: TimelineLength = TimelineLength.MINUTE): TimelinePlan? = TimelinePlanner.plan(TimelineJourneys.find(facts, this), length)
    suspend fun history(vararg files: TimelineSynthetic) = TimelineAnalyzer(this).analyze(files.map { it.file() })
    suspend fun facts(edits: TimelineEdits = TimelineEdits(), build: TimelineSynthetic.() -> Unit) = TimelineFacts(history(TimelineSynthetic().apply(build)), this, edits)
}
