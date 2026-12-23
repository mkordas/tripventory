package io.tripventory.achievements.infrastructure

import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.achievements.application.LocalLensMembership
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.footprint.FootprintResult
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.BecauseKind
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Component
import java.util.UUID

/** Uses only canonical counted-country provenance and the existing reviewed city and UNESCO collections. */
@Component
class CountryDepthMembership(private val jdbc: JdbcTemplate, private val worldSets: WorldSetCatalogLoader) {
    fun resolve(members: List<CountryMemberFact>, footprint: FootprintResult?, sightSets: Map<String, Set<String>>): Map<String, Set<String>> {
        if (footprint == null) return emptyMap()
        val identities = loadGeoNamesIds(jdbc, footprint.cities.keys.map(UUID::fromString))
        val result = evaluateDepth(members, footprint, sightSets, identities, worldSets.catalog).toMutableMap()
        val eligiblePlaces = sightSets.values.flatten().toSet()
        // Only single point geometries with no serial components; a centroid of a broad
        // landscape or a distant UNESCO component is not a recorded local attraction point.
        val actualPlaces = eligiblePlaces.intersect(footprint.places.filterValues { it.any(::physicalVisit) }.keys)
        val points = if (actualPlaces.isEmpty()) emptyList() else jdbc.query(
            """SELECT g.geo_entity_id, ST_Y(g.geom), ST_X(g.geom)
                 FROM geo_entity_geometry g
                 JOIN geo_entity e ON e.id = g.geo_entity_id AND e.entity_type = 'ATTRACTION'
                WHERE g.geo_entity_id = ANY(?::uuid[]) AND g.geometry_role = 'PRIMARY'
                  AND ST_GeometryType(g.geom) = 'ST_Point' AND NOT ST_IsEmpty(g.geom)
                  AND NOT EXISTS (SELECT 1 FROM geo_entity_geometry c WHERE c.geo_entity_id = g.geo_entity_id
                     AND (c.geometry_role = 'COMPONENT_POINT' OR (c.geometry_role = 'PRIMARY' AND c.id <> g.id)))""".trimIndent(),
            { rs, _ -> LocalLensMembership.Point(rs.getString(1), rs.getDouble(2), rs.getDouble(3)) },
            actualPlaces.map(UUID::fromString).toTypedArray(),
        )
        result[LocalLensMembership.SET_ID] = LocalLensMembership.witnesses(points)
        return result
    }

    companion object {
        private fun physicalVisit(because: Because): Boolean =
            because.kind == BecauseKind.DIRECT_VISIT || because.kind == BecauseKind.TRIP_STOP

        /** Exact per-country facts only, pure so correction/side and identity cases can be tested without SQL. */
        internal fun evaluateDepth(members: List<CountryMemberFact>, footprint: FootprintResult,
                                   sightSets: Map<String, Set<String>>, identities: Map<String, Set<Long>>,
                                   catalog: io.tripventory.sets.application.WorldSetCatalog): Map<String, Set<String>> {
            val citiesBySource = footprint.cities.flatMap { (id, witnesses) -> witnesses.map { it.sourceId to id } }
                .groupBy({ it.first }, { it.second })
            val placesBySource = footprint.places.flatMap { (id, witnesses) -> witnesses.filter(::physicalVisit).map { it.sourceId to id } }
                .groupBy({ it.first }, { it.second })
            val beyond = linkedSetOf<String>()
            val portraits = linkedSetOf<String>()
            for (country in members.filter { "UN_MEMBER_STATE" in it.categoryCodes }) {
                val iso = country.isoAlpha3 ?: continue
                val key = country.geoEntityId.toString()
                val sources = footprint.territorialUnits[key].orEmpty().mapTo(hashSetOf()) { it.sourceId }
                val cities = sources.flatMapTo(hashSetOf()) { citiesBySource[it].orEmpty() }
                val hasCapital = cities.any { catalog.isNationalCapital(listOf(iso), identities[it].orEmpty()) }
                val nonCapitals = cities.filter { city ->
                    // No legacy name fallback or invisible secondary city credit.
                    catalog.isTopCity(listOf(iso), identities[city].orEmpty(), emptySet()) &&
                        !catalog.isNationalCapital(listOf(iso), identities[city].orEmpty())
                }
                if (nonCapitals.size >= 2) beyond += key
                if (hasCapital && nonCapitals.isNotEmpty()) {
                    val places = sources.flatMapTo(hashSetOf()) { placesBySource[it].orEmpty() }
                    val cultural = places.intersect(sightSets["UNESCO_CULTURAL"].orEmpty())
                    val natural = places.intersect(sightSets["UNESCO_NATURAL"].orEmpty())
                    if (cultural.isNotEmpty() && natural.isNotEmpty() && (cultural + natural).size >= 2) portraits += key
                }
            }
            val result = mutableMapOf(BEYOND_CAPITAL to beyond.toSet())
            if ("UNESCO_CULTURAL" in sightSets && "UNESCO_NATURAL" in sightSets) result[COUNTRY_PORTRAIT] = portraits
            val eligiblePlaces = sightSets.values.flatten().toSet()
            result[FOUR_CHAPTERS] = footprint.places.filter { (id, evidence) ->
                id in eligiblePlaces && evidence.filter { physicalVisit(it) && it.quarterKnown }
                    .mapNotNull { it.occurredOn?.monthNumber }.map { (it - 1) / 3 }.toSet().size == 4
            }.keys
            return result
        }

        const val BEYOND_CAPITAL = "UN_COUNTRIES_TWO_NON_CAPITAL_TOP_CITIES"
        const val COUNTRY_PORTRAIT = "UN_COUNTRIES_CAPITAL_CITY_CULTURAL_NATURAL"
        const val FOUR_CHAPTERS = "CURATED_PLACES_ALL_FOUR_QUARTERS"
        val SET_IDS = setOf(BEYOND_CAPITAL, COUNTRY_PORTRAIT, FOUR_CHAPTERS, LocalLensMembership.SET_ID)
    }
}

internal fun loadGeoNamesIds(jdbc: JdbcTemplate, entityIds: Collection<UUID>): Map<String, Set<Long>> {
    if (entityIds.isEmpty()) return emptyMap()
    return jdbc.query(
        """SELECT geo_entity_id, external_id FROM geo_entity_external_id
            WHERE source_code = 'GEONAMES' AND geo_entity_id = ANY(?::uuid[])""".trimIndent(),
        { rs, _ -> rs.getString(1) to rs.getString(2).toLongOrNull() }, entityIds.toTypedArray(),
    ).groupBy({ it.first }, { it.second }).mapValues { (_, ids) -> ids.filterNotNull().toSet() }
}
