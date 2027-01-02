package io.tripventory.geography.infrastructure.jdbc

import io.tripventory.shared.domain.HumanCount
import io.tripventory.countries.application.TouristArrivals
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.api.EntityGeometryDto
import io.tripventory.shared.api.GeoPointDto
import io.tripventory.shared.domain.CityRarity
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.offline.airports.AirportRarityExplanation
import io.tripventory.shared.offline.airports.AirportRarityInputs
import io.tripventory.shared.offline.airports.AirportRarityV2
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.JsonNode
import tools.jackson.module.kotlin.jacksonObjectMapper
import java.util.UUID

/** A tier plus the plain-language `because` behind it (Tier B: derived at read time, never stored). */
data class CardRarity(val tier: RarityTier, val because: String, val estimated: Boolean = false)

/**
 * Geometry and rarity for the Collectible Entity Card (TV-284). Every lookup is by the entity's own id (indexed, `O(1)` rows),
 * so the card never scans the `geo_entity` graph.
 */
@Repository
class JdbcEntityCardExtras(private val jdbc: JdbcTemplate, private val worldSets: WorldSetCatalogLoader) {
    private val mapper = jacksonObjectMapper()

    /** Simplified drawable geometry: PRIMARY (point or polygon) plus every `COMPONENT_POINT` of a serial place. */
    fun geometry(id: UUID): EntityGeometryDto? {
        val rows = jdbc.query(
            """SELECT g.geometry_role,
                      ST_AsGeoJSON(CASE WHEN GeometryType(g.geom) IN ('POINT','MULTIPOINT') THEN g.geom
                                        ELSE ST_SimplifyPreserveTopology(g.geom, GREATEST(0.0005, sqrt(GREATEST(ST_Area(g.geom), 0)) / 150)) END) AS gj
                 FROM geo_entity_geometry g
                WHERE g.geo_entity_id = ? AND g.geometry_role IN ('PRIMARY','COMPONENT_POINT')
                ORDER BY g.geometry_role, g.created_at LIMIT ?""".trimIndent(),
            { rs, _ -> rs.getString("geometry_role") to rs.getString("gj") }, id, MAX_GEOMETRY_ROWS
        )
        val points = mutableListOf<GeoPointDto>()
        val outlines = mutableListOf<List<GeoPointDto>>()
        val components = mutableListOf<GeoPointDto>()
        rows.forEach { (role, json) ->
            val node = runCatching { mapper.readTree(json) }.getOrNull() ?: return@forEach
            if (role == "COMPONENT_POINT") collect(node, components, outlines) else collect(node, points, outlines)
        }
        // The only component of a place is the place itself. A second dot next to it would look like another place.
        if (components.size == 1 && (points.isNotEmpty() || outlines.isNotEmpty())) components.clear()
        return EntityGeometryDto(points.take(MAX_POINTS), outlines.sortedByDescending { it.size }.take(MAX_RINGS).map(::thin), components.take(MAX_POINTS))
            .takeUnless { it.isEmpty }
    }

    private fun collect(node: JsonNode, points: MutableList<GeoPointDto>, outlines: MutableList<List<GeoPointDto>>) {
        val coords = node.get("coordinates")
        when (node.get("type")?.asString()) {
            "Point" -> point(coords)?.let(points::add)
            "MultiPoint" -> coords?.forEach { c -> point(c)?.let(points::add) }
            "Polygon" -> coords?.forEach { ring -> ring(ring).takeIf { it.size >= 3 }?.let(outlines::add) }
            "MultiPolygon" -> coords?.forEach { poly -> poly.forEach { ring -> ring(ring).takeIf { it.size >= 3 }?.let(outlines::add) } }
        }
    }

    private fun point(c: JsonNode?): GeoPointDto? =
        if (c != null && c.size() >= 2) GeoPointDto(latitude = c.get(1).asDouble(), longitude = c.get(0).asDouble()) else null

    /** Keeps at most [MAX_RING_VERTICES] evenly spaced vertices, always the first and last, so a ring keeps its shape and closure. */
    private fun thin(ring: List<GeoPointDto>): List<GeoPointDto> {
        if (ring.size <= MAX_RING_VERTICES) return ring
        val step = (ring.size - 1).toDouble() / (MAX_RING_VERTICES - 1)
        return (0 until MAX_RING_VERTICES).map { ring[(it * step).toInt().coerceAtMost(ring.lastIndex)] }
    }

    private fun ring(r: JsonNode): List<GeoPointDto> = r.mapNotNull(::point)

    /** Country tier from cited leisure arrivals; null when the catalogue has no estimate (Tier E, never guessed). */
    fun countryRarity(id: UUID, language: String = "en"): CardRarity? = countryRarityOf(listOf(id), language)?.second

    /** First of [ids] (closest first) that is a country with an arrivals estimate, with its rarity. */
    private fun countryRarityOf(ids: List<UUID>, language: String = "en"): Pair<UUID, CardRarity>? {
        if (ids.isEmpty()) return null
        val rows = jdbc.query(
            "SELECT geo_entity_id, iso_3166_1_alpha2, map_key FROM territorial_unit_detail WHERE geo_entity_id = ANY(?)",
            { rs, _ -> Triple(UUID.fromString(rs.getString(1)), rs.getString(2)?.trim(), rs.getString(3)) }, ids.toTypedArray()
        ).associateBy { it.first }
        return ids.firstNotNullOfOrNull { id ->
            val (_, alpha2, mapKey) = rows[id] ?: return@firstNotNullOfOrNull null
            val visitors = TouristArrivals.of(alpha2, mapKey?.takeIf(String::isNotBlank)) ?: return@firstNotNullOfOrNull null
            val rarity = CountryRarity.of(visitors) ?: return@firstNotNullOfOrNull null
            id to CardRarity(rarity.tier, if (language == "pl")
                "około ${PolishRarityEvidence.count(visitors.toLong())} zagranicznych odwiedzających w celach wypoczynkowych rocznie (szacunek katalogowy)"
            else "about ${HumanCount.of(visitors.toLong())} international leisure visitors a year (catalogue estimate)")
        }
    }

    /**
     * City rarity only for national capitals and the World Top Cities 250 (OD-11); any other city returns null and stays internal.
     * Uses the same accessibility rule as places, fed by the parent country's tier (RV-03).
     */
    fun cityRarity(id: UUID, name: String, countryIds: List<UUID>, language: String = "en"): CardRarity? {
        if (countryIds.isEmpty()) return null
        val (capital, top) = curation(id, name, countryIds)
        val country = countryRarityOf(countryIds)?.second?.tier
        val result = CityRarity.of(capital, top, PlaceRarityInputs(countryRarity = country)) ?: return null
        if (country == null) return null
        val because = if (language == "pl") PolishRarityEvidence.place(PlaceRarityInputs(countryRarity = country), result.basis) +
            if (capital) " (stolica państwa)" else " (250 najważniejszych miast świata)"
        else result.because + if (capital) " (national capital)" else " (World Top Cities 250)"
        return CardRarity(result.tier, because)
    }

    /** Both false means the city stays internal (OD-11). Resolved Top Cities use their pinned GeoNames identity. */
    private fun curation(id: UUID, name: String, countryIds: List<UUID>): Pair<Boolean, Boolean> {
        val iso3 = jdbc.query(
            "SELECT iso_3166_1_alpha3 FROM territorial_unit_detail WHERE geo_entity_id = ANY(?) AND iso_3166_1_alpha3 IS NOT NULL",
            { rs, _ -> rs.getString(1).trim() }, countryIds.toTypedArray()
        ).toSet()
        val catalog = worldSets.catalog
        val geoNamesIds = jdbc.queryForList(
            "SELECT external_id FROM geo_entity_external_id WHERE geo_entity_id = ? AND source_code = 'GEONAMES'",
            String::class.java, id
        ).mapNotNull { it?.toLongOrNull() }.toSet()
        return catalog.isNationalCapital(iso3, geoNamesIds) to
            catalog.isTopCity(iso3, geoNamesIds, setOf(name))
    }

    /** True for a national capital or a World Top Cities 250 city: the only cities with visible progress (OD-11). */
    fun isCuratedCity(id: UUID, name: String, countryIds: List<UUID>): Boolean =
        countryIds.isNotEmpty() && curation(id, name, countryIds).let { it.first || it.second }

    /** AirportRarity v2 from the airport's own catalogue facts; null when it has no tier (general aviation, no figure, closed). */
    fun airportRarity(id: UUID, lifecycleStatus: String, language: String = "en"): CardRarity? {
        val inputs = jdbc.query(
            """SELECT annual_passengers, annual_enplanements, scheduled_service, within_150km_major_hub, elevation_meters, shortest_commercial_runway_meters,
                      unusual_surface_code, special_approach_code, vaulted_historic_tier
                 FROM airport_detail WHERE geo_entity_id = ?""".trimIndent(),
            { rs, _ ->
                AirportRarityInputs(
                    lifecycleStatus = lifecycleStatus,
                    annualPassengers = rs.getObject("annual_passengers")?.let { (it as Number).toLong() },
                    annualEnplanements = rs.getObject("annual_enplanements")?.let { (it as Number).toLong() },
                    scheduledService = rs.getObject("scheduled_service")?.let { rs.getBoolean("scheduled_service") },
                    within150kmMajorHub = rs.getObject("within_150km_major_hub")?.let { rs.getBoolean("within_150km_major_hub") },
                    elevationMeters = rs.getObject("elevation_meters")?.let { (it as Number).toInt() },
                    shortestCommercialRunwayMeters = rs.getObject("shortest_commercial_runway_meters")?.let { (it as Number).toInt() },
                    unusualSurfaceCode = rs.getString("unusual_surface_code"),
                    specialApproachCode = rs.getString("special_approach_code"),
                    vaultedHistoricTier = rs.getString("vaulted_historic_tier")?.let { n -> RarityTier.entries.firstOrNull { it.name == n } }
                )
            }, id
        ).firstOrNull() ?: return null
        val assessment = AirportRarityV2.assess(inputs)
        val tier = assessment.tier ?: return null
        val passengers = when {
            assessment.passengerFigureEstimated -> "about ${inputs.annualEnplanements?.let(AirportRarityV2::estimatedPassengers)} passengers a year (estimated from ${inputs.annualEnplanements} enplanements, not a verified total)"
            else -> inputs.annualPassengers?.let { "$it passengers a year" }
        }
        val because = when (assessment.explanationCode) {
            AirportRarityExplanation.VAULTED_HISTORIC -> "closed commercial airport kept as a vaulted icon"
            AirportRarityExplanation.HUB_CAPPED -> "$passengers, capped at Rare because a major hub is within 150 km"
            AirportRarityExplanation.ESTIMATED_HUB_CAPPED -> "$passengers, capped at Rare because a major hub is within 150 km"
            AirportRarityExplanation.EXTREMITY_PROMOTED -> "$passengers, one tier up for a physical extremity (${assessment.traits.joinToString { it.name.lowercase().replace('_', ' ') }})"
            AirportRarityExplanation.ESTIMATED_EXTREMITY_PROMOTED -> "$passengers, one tier up for a physical extremity (${assessment.traits.joinToString { it.name.lowercase().replace('_', ' ') }})"
            AirportRarityExplanation.HUB_CAPPED_EXTREMITY_PROMOTED -> "$passengers, capped by a major hub within 150 km, then one tier up for a physical extremity"
            AirportRarityExplanation.ESTIMATED_HUB_CAPPED_EXTREMITY_PROMOTED -> "$passengers, capped by a major hub within 150 km, then one tier up for a physical extremity"
            else -> passengers ?: "passenger figure"
        }
        return CardRarity(
            tier, if (language == "pl") PolishRarityEvidence.airport(inputs, assessment.explanationCode) else because,
            estimated = assessment.passengerFigureEstimated
        )
    }

    private companion object {
        const val MAX_GEOMETRY_ROWS = 200
        const val MAX_POINTS = 200
        const val MAX_RINGS = 60
        const val MAX_RING_VERTICES = 600
    }
}
