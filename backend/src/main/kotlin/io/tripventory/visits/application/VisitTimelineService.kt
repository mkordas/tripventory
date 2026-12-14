package io.tripventory.visits.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRarity
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRaritySql
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityBasis
import io.tripventory.shared.domain.PlaceRarityInputs
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.util.UUID

/**
 * Unified read model for explicit visit episodes and explicitly saved retrospective transport stops.
 * GPS track points are intentionally absent: passing through a coordinate is not a user-confirmed visit.
 * Historical city stops remain separate events and are never materialized as VisitEpisode rows.
 */
data class VisitTimelineEntry(
    val id: String,
    val eventType: String,
    val activityId: UUID,
    val geoEntityId: UUID,
    val placeName: String,
    val startsOn: LocalDate?,
    val endsOn: LocalDate?,
    val precision: String,
    val source: String,
    val confidence: String,
    val notes: String?,
    val relatedActivityTitle: String?,
    val travelMode: String?,
    val stopOrdinal: Int?,
    val createdAt: Instant,
    val entityType: String? = null,
    val latitude: Double? = null,
    val longitude: Double? = null,
    val elevationMeters: Int? = null,
    val rarityTier: String? = null
)

@Service
class VisitTimelineService(private val jdbc: JdbcTemplate) {
    @Transactional(readOnly = true)
    fun list(userId: UUID, languageTag: String): List<VisitTimelineEntry> {
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val episodes = jdbc.query(
            """SELECT v.id, v.activity_id, v.geo_entity_id,
                      COALESCE(place_label.name, place.canonical_name) AS place_name,
                      v.starts_on, v.ends_on, v.date_precision, v.source, v.notes,
                      v.created_at, v.parent_episode_id,
                      place.entity_type,
                      ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude,
                      pd.elevation_meters, pd.annual_visitors, pd.visitors_source,
                       ${attractionCountryRaritySql("place.id")} AS country_rarity_keys,
                      pd.nearest_hub_km, COALESCE(pd.is_roadless_island, FALSE) AS is_roadless_island
                 FROM visit_episode v
                 JOIN geo_entity place ON place.id = v.geo_entity_id
                 JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                                      AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                 LEFT JOIN place_detail pd ON pd.geo_entity_id = place.id
                 LEFT JOIN LATERAL (
                    SELECT geom FROM geo_entity_geometry
                     WHERE geo_entity_id = place.id AND geometry_role = 'PRIMARY'
                     ORDER BY created_at LIMIT 1
                 ) g ON TRUE
                 LEFT JOIN LATERAL (
                    SELECT n.name FROM geo_entity_name n
                     WHERE n.geo_entity_id = place.id AND lower(n.language_tag) IN (?, ?, 'en')
                     ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                              n.is_preferred_name DESC, n.name_type, n.name
                     LIMIT 1
                 ) place_label ON TRUE
                WHERE v.user_id = ?""".trimIndent(),
            { rs, _ -> rs.toVisitTimelineEntry() },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId
        )
        val stops = jdbc.query(
            """SELECT s.id, trip.activity_id, s.city_geo_entity_id,
                      COALESCE(place_label.name, place.canonical_name) AS place_name,
                      s.arrival_on, s.departure_on, s.note, trip.title, trip.travel_mode,
                      s.ordinal, trip.created_at,
                      place.entity_type,
                      ST_Y(ST_PointOnSurface(g.geom)) AS latitude,
                      ST_X(ST_PointOnSurface(g.geom)) AS longitude
                 FROM road_trip_city_stop s
                 JOIN road_trip_entry trip ON trip.id = s.road_trip_id AND trip.user_id = s.user_id
                 JOIN activity a ON a.id = trip.activity_id AND a.user_id = trip.user_id
                                      AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                 JOIN geo_entity place ON place.id = s.city_geo_entity_id AND place.entity_type = 'CITY'
                 LEFT JOIN LATERAL (
                    SELECT geom FROM geo_entity_geometry
                     WHERE geo_entity_id = place.id AND geometry_role = 'PRIMARY'
                     ORDER BY created_at LIMIT 1
                 ) g ON TRUE
                 LEFT JOIN LATERAL (
                    SELECT n.name FROM geo_entity_name n
                     WHERE n.geo_entity_id = place.id AND lower(n.language_tag) IN (?, ?, 'en')
                     ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                              n.is_preferred_name DESC, n.name_type, n.name
                     LIMIT 1
                 ) place_label ON TRUE
                WHERE s.user_id = ? AND trip.user_id = ?
                  AND trip.capture_mode = 'HISTORICAL_CITIES' AND trip.status = 'COMPLETED'""".trimIndent(),
            { rs, _ -> rs.toTransportStopTimelineEntry() },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId, userId
        )
        return (episodes + stops).sortedWith(
            compareBy<VisitTimelineEntry> { (it.startsOn ?: it.endsOn) == null }
                .thenByDescending { it.startsOn ?: it.endsOn }
                .thenBy { it.stopOrdinal ?: Int.MAX_VALUE }
                .thenBy { it.createdAt }
                .thenBy { it.id }
        )
    }

    private fun ResultSet.toVisitTimelineEntry(): VisitTimelineEntry {
        val entityType = getString("entity_type")
        val elevation = getObject("elevation_meters")?.let { (it as Number).toInt() }
        val rarityTier = if (entityType == "ATTRACTION") {
            PlaceRarity.of(
                PlaceRarityInputs(
                    annualVisitors = getObject("annual_visitors")?.let { (it as Number).toLong() },
                    visitorsSource = getString("visitors_source"),
                     countryRarity = attractionCountryRarity(),
                    nearestHubKm = getObject("nearest_hub_km")?.let { (it as Number).toDouble() },
                    elevationMeters = elevation,
                    isRoadlessIsland = getBoolean("is_roadless_island")
                )
            ).takeIf { it.basis == PlaceRarityBasis.CITED_VISITORS || it.because != NO_DATA_BECAUSE }?.tier?.name
        } else null
        return VisitTimelineEntry(
            id = "visit:${getObject("id", UUID::class.java)}",
            eventType = "VISIT",
            activityId = getObject("activity_id", UUID::class.java),
            geoEntityId = getObject("geo_entity_id", UUID::class.java),
            placeName = getString("place_name"),
            startsOn = getDate("starts_on")?.toLocalDate(),
            endsOn = getDate("ends_on")?.toLocalDate(),
            precision = getString("date_precision"),
            source = getString("source"),
            confidence = if (getString("source") == "DERIVED_PROPAGATION") "DERIVED_EXPLICIT_RULE" else "USER_RECORDED",
            notes = getString("notes"),
            relatedActivityTitle = null,
            travelMode = null,
            stopOrdinal = null,
            createdAt = getTimestamp("created_at").toInstant(),
            entityType = entityType,
            latitude = getObject("latitude")?.let { (it as Number).toDouble() },
            longitude = getObject("longitude")?.let { (it as Number).toDouble() },
            elevationMeters = elevation,
            rarityTier = rarityTier
        )
    }

    private fun ResultSet.toTransportStopTimelineEntry(): VisitTimelineEntry {
        val arrival = getDate("arrival_on")?.toLocalDate()
        val departure = getDate("departure_on")?.toLocalDate()
        val precision = when {
            arrival == null || departure == null -> "UNKNOWN"
            arrival == departure -> "EXACT_DAY"
            else -> "DATE_RANGE"
        }
        return VisitTimelineEntry(
            id = "stop:${getObject("id", UUID::class.java)}",
            eventType = "TRANSPORT_STOP",
            activityId = getObject("activity_id", UUID::class.java),
            geoEntityId = getObject("city_geo_entity_id", UUID::class.java),
            placeName = getString("place_name"),
            startsOn = arrival,
            endsOn = departure,
            precision = precision,
            source = "HISTORICAL_TRANSPORT_STOP",
            confidence = "EXPLICIT_SAVED_STOP",
            notes = getString("note"),
            relatedActivityTitle = getString("title"),
            travelMode = getString("travel_mode"),
            stopOrdinal = getInt("ordinal"),
            createdAt = getTimestamp("created_at").toInstant(),
            entityType = getString("entity_type"),
            latitude = getObject("latitude")?.let { (it as Number).toDouble() },
            longitude = getObject("longitude")?.let { (it as Number).toDouble() }
        )
    }

    private companion object {
        const val NO_DATA_BECAUSE = "no visitor figure or accessibility data"
    }
}
