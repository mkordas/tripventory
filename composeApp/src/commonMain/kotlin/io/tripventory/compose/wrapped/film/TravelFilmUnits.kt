package io.tripventory.compose.wrapped.film

import io.tripventory.compose.UiLanguages
import io.tripventory.compose.globe.isoFlagEmoji
import io.tripventory.compose.map.TerritoryNames
import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import io.tripventory.shared.domain.wrapped.TravelFilmPoint

/**
 * Films always name the smallest territory that Tripventory knows: Saba and not the Caribbean Netherlands, Scotland and not the
 * United Kingdom. It is independent of what the person counts as a country and changes nothing outside the films.
 */
internal class TravelFilmUnits(rings: List<WorldMapRing>) {
    private val byKey = rings.filter { it.countryKey in UNITS }.groupBy { it.countryKey }

    fun name(point: TravelFilmPoint): TravelFilmPoint {
        val lon = point.longitude?.toFloat() ?: return point
        val lat = point.latitude?.toFloat() ?: return point
        val split = SPLIT[point.countryKey]
        val key = if (split != null) split.minByOrNull { away(it, lon, lat) }?.takeIf { it in byKey }
            else WITHIN[point.countryKey]?.firstOrNull { unit -> byKey[unit].orEmpty().any { inside(it, lon, lat) } }
        if (key == null) return point
        return point.copy(country = TerritoryNames.nameFor(key, UiLanguages.fromTag("en")), countryKey = key, flagEmoji = isoFlagEmoji(key), flagAssetKey = FLAGS[key] ?: key)
    }

    /** Zero inside the outline. The outlines are simplified, so an airport by the sea can stand just outside. */
    private fun away(key: String, lon: Float, lat: Float): Float = byKey[key].orEmpty().minOfOrNull { ring ->
        if (inside(ring, lon, lat)) 0f
        else (0 until ring.coordinates.size step 2).minOf { i -> (ring.coordinates[i] - lon).let { it * it } + (ring.coordinates[i + 1] - lat).let { it * it } }
    } ?: Float.MAX_VALUE

    private fun inside(ring: WorldMapRing, lon: Float, lat: Float): Boolean {
        if (lon < ring.minLon || lon > ring.maxLon || lat < ring.minLat || lat > ring.maxLat) return false
        val p = ring.coordinates
        var odd = false
        var j = p.size - 2
        for (i in p.indices step 2) {
            if ((p[i + 1] > lat) != (p[j + 1] > lat) && lon < (p[j] - p[i]) * (lat - p[i + 1]) / (p[j + 1] - p[i + 1]) + p[i]) odd = !odd
            j = i
        }
        return odd
    }

    companion object {
        /** Territories that consist of their units, so every place belongs to exactly one. */
        private val SPLIT: Map<String, Set<String>> = WorldMapData.ISO_EXPANDED_GROUPS.values.toMap() + (WorldMapData.UK_PARENT_KEY to WorldMapData.UK_CONSTITUENT_KEYS)
        /** Units inside another territory; a place belongs to one only when it stands within its outline. */
        private val WITHIN = mapOf(
            "CYP" to listOf("NORTHERN_CYPRUS"), "SOM" to listOf("SOMALILAND"), "GEO" to listOf("ABKHAZIA", "SOUTH_OSSETIA"),
            "MDA" to listOf("TRANSNISTRIA"), "SRB" to listOf("KOSOVO"),
        )
        private val UNITS = SPLIT.values.flatten().toSet() + WITHIN.values.flatten()
        /** Units that fly the flag of a larger one. */
        private val FLAGS = mapOf("SVALBARD" to "NORWAY", "JAN_MAYEN" to "NORWAY", "GUERNSEY_ISLAND" to "GUERNSEY", "SAINT_HELENA_ISLAND" to "SAINT_HELENA")
    }
}
