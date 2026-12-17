package io.tripventory.aviation.application

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.domain.UnescoPinCategory
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRarity
import io.tripventory.geography.infrastructure.jdbc.attractionCountryRaritySql
import io.tripventory.shared.domain.PlaceRarity
import io.tripventory.shared.domain.PlaceRarityInputs
import io.tripventory.shared.domain.intelligence.DiscoveryAirport
import io.tripventory.shared.domain.intelligence.DiscoveryFlight
import io.tripventory.shared.domain.intelligence.DiscoveryPrompt
import io.tripventory.shared.domain.intelligence.DiscoveryPromptDetector
import io.tripventory.shared.domain.intelligence.DiscoveryPromptKind
import io.tripventory.shared.domain.intelligence.DiscoverySight
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.LocalDate
import java.util.UUID
import kotlin.math.cos

data class DiscoveryPromptsView(
    val prompts: List<DiscoveryPrompt>,
    val dismissedCount: Int,
    /** The sight search distance used for this answer. */
    val radiusKm: Int = DiscoveryPromptDetector.WONDER_RADIUS_KM.toInt(),
    /** The next wider search distance the user may ask for, or `null` at the maximum or with fewer than two flights. */
    val nextRadiusKm: Int? = null
)

/**
 * TV-256: Discovery Inbox (Epistemic Tier C). Prompts are derived at read time from the user's completed flights
 * and the sight catalogue; nothing here writes to flights, stays or visits. The only stored state is a dismissal.
 */
@Service
class DiscoveryPromptService(private val jdbc: JdbcTemplate) {

    @Transactional(readOnly = true)
    fun prompts(userId: UUID, language: LanguagePreferences, requestedRadiusKm: Int? = null): DiscoveryPromptsView {
        val step = DiscoveryPromptDetector.WONDER_RADIUS_STEP_KM
        val maxRadius = DiscoveryPromptDetector.WONDER_MAX_RADIUS_KM.toInt()
        val radiusKm = ((requestedRadiusKm ?: step) / step * step).coerceIn(step, maxRadius)
        val flights = loadFlights(userId)
        if (flights.size < 2) return DiscoveryPromptsView(emptyList(), 0, radiusKm, null)
        val threshold = jdbc.query(
            "SELECT transit_threshold_minutes FROM user_country_counting_options WHERE user_id = ?",
            { rs, _ -> rs.getInt(1) },
            userId
        ).firstOrNull() ?: DiscoveryPromptDetector.DEFAULT_TRANSIT_THRESHOLD_MINUTES
        val sightCache = HashMap<String, List<DiscoverySight>>()
        val dismissed = jdbc.queryForList(
            "SELECT prompt_key FROM discovery_prompt_dismissal WHERE user_id = ?", String::class.java, userId
        ).toSet()
        // Dismissed sights are dropped before the per-stay cap, so a wider search can surface the next ones.
        val detected = DiscoveryPromptDetector.detect(flights, threshold, radiusKm.toDouble(), { it in dismissed }) { airport ->
            sightCache.getOrPut(airport.id) { sightsNear(userId, airport, language, radiusKm) }
        }
        val airportTrips = if (detected.any { it.kind == DiscoveryPromptKind.OPEN_JAW_GAP }) {
            roadTripsByAirportPair(userId)
        } else emptyMap()
        val sourced = detected.map { prompt ->
            when (prompt.kind) {
                DiscoveryPromptKind.OPEN_JAW_GAP -> prompt.copy(roadTripId = airportTrips[prompt.airportIds.sorted()])
                DiscoveryPromptKind.NEARBY_WONDER -> prompt.copy(gpxCandidateId = prompt.sightId)
                else -> prompt
            }
        }
        val open = sourced.filter { it.key !in dismissed }
        return DiscoveryPromptsView(open, sourced.size - open.size, radiusKm, (radiusKm + step).takeIf { it <= maxRadius })
    }

    @Transactional
    fun dismiss(userId: UUID, key: String) {
        jdbc.update(
            """INSERT INTO discovery_prompt_dismissal(user_id, prompt_key) VALUES (?, ?)
               ON CONFLICT (user_id, prompt_key) DO NOTHING""".trimIndent(),
            userId, key
        )
    }

    private fun loadFlights(userId: UUID): List<DiscoveryFlight> = jdbc.query(
        """SELECT a.id,
                  f.time_precision,
                  o.geo_entity_id AS origin_id, o.current_iata_code AS origin_iata, o.latitude AS origin_lat, o.longitude AS origin_lon,
                  d.geo_entity_id AS dest_id, d.current_iata_code AS dest_iata, d.latitude AS dest_lat, d.longitude AS dest_lon,
                  COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS departure_at,
                  COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arrival_at,
                  (EXTRACT(HOUR FROM COALESCE(f.actual_arrival_local, f.scheduled_arrival_local))::int * 60
                   + EXTRACT(MINUTE FROM COALESCE(f.actual_arrival_local, f.scheduled_arrival_local))::int) AS arrival_minute,
                  COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date) AS departure_day,
                  COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) AS arrival_day,
                  EXISTS (SELECT 1 FROM flight_country_stay_override s WHERE s.activity_id = a.id AND s.user_id = a.user_id) AS stay_decided,
                  (SELECT s.mode FROM flight_country_stay_override s WHERE s.activity_id = a.id AND s.user_id = a.user_id) AS stay_mode
             FROM activity a
             JOIN flight_activity f ON f.activity_id = a.id
             JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
             JOIN airport_detail d ON d.geo_entity_id = COALESCE(CASE WHEN f.flight_status = 'DIVERTED' THEN f.actual_destination_airport_id END, f.destination_airport_id)
            WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
              AND f.flight_status IN ('COMPLETED', 'DIVERTED')""".trimIndent(),
        { rs, _ ->
            val dateOnly = rs.getString("time_precision") == "DATE_ONLY"
            DiscoveryFlight(
                flightId = rs.getObject("id", UUID::class.java).toString(),
                origin = airport(rs, "origin"),
                destination = airport(rs, "dest"),
                departureDay = rs.getObject("departure_day", LocalDate::class.java).toEpochDay(),
                arrivalDay = rs.getObject("arrival_day", LocalDate::class.java).toEpochDay(),
                departureAtMillis = if (dateOnly) null else rs.getTimestamp("departure_at")?.toInstant()?.toEpochMilli(),
                arrivalAtMillis = if (dateOnly) null else rs.getTimestamp("arrival_at")?.toInstant()?.toEpochMilli(),
                stayDecided = rs.getBoolean("stay_decided"),
                stayMode = rs.getString("stay_mode"),
                arrivalMinuteOfDay = if (dateOnly) null else rs.getObject("arrival_minute")?.let { (it as Number).toInt() }
            )
        },
        userId
    )

    private fun airport(rs: java.sql.ResultSet, prefix: String): DiscoveryAirport {
        val lat = rs.getObject("${prefix}_lat")?.let { (it as Number).toDouble() }
        val lon = rs.getObject("${prefix}_lon")?.let { (it as Number).toDouble() }
        return DiscoveryAirport(
            id = rs.getObject("${prefix}_id", UUID::class.java).toString(),
            iata = rs.getString("${prefix}_iata")?.trim()?.takeIf(String::isNotEmpty),
            coordinates = if (lat != null && lon != null) GeoCoordinate(lat, lon) else null
        )

    /**
     * TV-359: links a prompt only to the unique airport trip with exactly the same two airport stops. Ambiguous pairs stay unlinked.
     * This is an ownership-bounded read; no place/date matching or route is inferred.
     */
    private fun roadTripsByAirportPair(userId: UUID): Map<List<String>, String> {
        val stops = jdbc.query(
            """SELECT t.id AS trip_id, s.city_geo_entity_id AS stop_id, ge.entity_type AS stop_type
                 FROM road_trip_entry t
                 JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                 JOIN road_trip_city_stop s ON s.road_trip_id = t.id AND s.user_id = t.user_id
                 JOIN geo_entity ge ON ge.id = s.city_geo_entity_id
                WHERE t.user_id = ?
                  AND t.capture_mode = 'HISTORICAL_CITIES'
                  AND a.deleted_at IS NULL
                  AND a.status <> 'SOFT_DELETED'
                  AND ge.entity_type = 'AIRPORT'
                ORDER BY t.created_at, s.ordinal""".trimIndent(),
            { rs, _ ->
                Triple(
                    rs.getObject("trip_id", UUID::class.java).toString(),
                    rs.getObject("stop_id", UUID::class.java).toString(),
                    rs.getString("stop_type")
                )
            },
            userId
        )
        return stops
            .groupBy(keySelector = { it.first }, valueTransform = { it.second to it.third })
            .filterValues { tripStops -> tripStops.size == 2 && tripStops.all { it.second == "AIRPORT" } }
            .entries
            .groupBy(keySelector = { entry -> entry.value.map { it.first }.sorted() }, valueTransform = { it.key })
            .filterValues { it.size == 1 }
            .mapValues { (_, value) -> value.single() }
    }
    }

    /** Catalogue attractions within the prompt radius of [airport]: an indexed bounding-box scan, never the whole catalogue. */
    private fun sightsNear(userId: UUID, airport: DiscoveryAirport, language: LanguagePreferences, radiusKm: Int): List<DiscoverySight> {
        val at = airport.coordinates ?: return emptyList()
        val radiusMeters = radiusKm * 1000.0
        // Bounding box in degrees wide enough for the radius in longitude at this latitude (a degree shrinks towards the poles).
        val boxDegrees = (radiusKm / (111.0 * cos(Math.toRadians(at.latitude)).coerceAtLeast(0.05)))
            .coerceIn(1.0, 90.0)
        return jdbc.query(
            """WITH origin AS (SELECT ST_SetSRID(ST_MakePoint(?, ?), 4326) AS pt)
               SELECT ge.id,
                      COALESCE(
                          (SELECT n.name FROM geo_entity_name n
                            WHERE n.geo_entity_id = ge.id AND lower(n.language_tag) IN (?, ?, 'en')
                            ORDER BY CASE WHEN lower(n.language_tag) = ? THEN 0 WHEN lower(n.language_tag) = ? THEN 1 ELSE 2 END,
                                     n.is_preferred_name DESC
                            LIMIT 1),
                          ge.canonical_name
                      ) AS name,
                      ST_Y(near.point) AS latitude, ST_X(near.point) AS longitude,
                      pd.unesco_ref, pd.category_code, ge.canonical_name AS canonical_name, pd.annual_visitors, pd.visitors_source, pd.nearest_hub_km,
                      pd.elevation_meters, pd.is_roadless_island,
                       ${attractionCountryRaritySql("ge.id")} AS country_rarity_keys,
                      EXISTS (
                          SELECT 1 FROM visit_episode v
                            LEFT JOIN activity va ON va.id = v.activity_id AND va.user_id = v.user_id
                           WHERE v.user_id = ? AND v.geo_entity_id = ge.id
                             AND (v.activity_id IS NULL OR (va.deleted_at IS NULL AND va.status <> 'SOFT_DELETED'))
                      ) AS visited
                 FROM geo_entity ge
                 JOIN place_detail pd ON pd.geo_entity_id = ge.id
                 CROSS JOIN origin
                 CROSS JOIN LATERAL (
                     SELECT ST_PointOnSurface(g.geom) AS point
                       FROM geo_entity_geometry g
                      WHERE g.geo_entity_id = ge.id
                        AND g.geometry_role IN ('PRIMARY', 'COMPONENT_POINT')
                        AND g.geom && ST_Expand(origin.pt, ?)
                        AND ST_DWithin(g.geom::geography, origin.pt::geography, ?)
                      ORDER BY ST_Distance(g.geom::geography, origin.pt::geography)
                      LIMIT 1
                 ) near
                WHERE ge.entity_type = 'ATTRACTION' AND ge.lifecycle_status = 'ACTIVE'""".trimIndent(),
            { rs, _ ->
                val rarity = PlaceRarity.of(
                    PlaceRarityInputs(
                        annualVisitors = rs.getObject("annual_visitors")?.let { (it as Number).toLong() },
                        visitorsSource = rs.getString("visitors_source"),
                     countryRarity = rs.attractionCountryRarity(),
                        nearestHubKm = rs.getObject("nearest_hub_km")?.let { (it as Number).toDouble() },
                        elevationMeters = rs.getObject("elevation_meters")?.let { (it as Number).toInt() },
                        isRoadlessIsland = rs.getBoolean("is_roadless_island")
                    )
                )
                DiscoverySight(
                    id = rs.getObject("id", UUID::class.java).toString(),
                    name = rs.getString("name"),
                    coordinates = GeoCoordinate(rs.getDouble("latitude"), rs.getDouble("longitude")),
                    tier = rarity.tier,
                    unesco = rs.getString("unesco_ref") != null,
                    alreadyVisited = rs.getBoolean("visited"),
                    categoryCode = pinCategory(rs.getString("category_code"), rs.getString("unesco_ref") != null, rs.getString("canonical_name"))
                )
            },
            at.longitude, at.latitude,
            language.exactTag, language.baseTag, language.exactTag, language.baseTag,
            userId, boxDegrees, radiusMeters
        )
    }

    /** UNESCO sites are all stored as `LANDMARK`; their English name picks a finer pin (ruins, church, castle, ...). Display only. */
    private fun pinCategory(category: String?, unesco: Boolean, canonicalName: String?): String? =
        if (unesco && (category == null || category == "LANDMARK") && canonicalName != null) {
            UnescoPinCategory.classify(canonicalName) ?: category
        } else category
}
