package io.tripventory.footprint.infrastructure.jdbc

import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingOverride
import io.tripventory.shared.domain.footprint.TripStopFact
import kotlinx.datetime.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcUserFootprintRepository(private val jdbc: JdbcTemplate) : UserFootprintRepository {

    override fun loadFacts(userId: UUID): UserFootprintFacts {
        val nonFlight = loadNonFlightFacts(userId, emptySet())
        return UserFootprintFacts(
            flights = flights(userId),
            stops = nonFlight.stops,
            visits = nonFlight.visits,
            achievements = achievements(userId),
            transitThresholdMinutes = jdbc.query(
                "SELECT transit_threshold_minutes FROM user_country_counting_options WHERE user_id = ?",
                { rs, _ -> rs.getInt(1) }, userId
            ).firstOrNull() ?: FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES
        )
    }

    override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?): NonFlightFootprintFacts {
        val airports = airportIds ?: flightAirportIds(userId)
        return checkNotNull(jdbc.query(
            """SELECT s.id, s.city_geo_entity_id AS entity_id,
                      COALESCE(s.arrival_on, s.departure_on, t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date) AS on_date,
                      NULL::uuid AS selected_unit, TRUE AS is_stop
                 FROM road_trip_city_stop s
                 JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
                 JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                WHERE s.user_id = ? AND NOT s.is_transit AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
               UNION ALL
               SELECT v.id, v.geo_entity_id, v.starts_on,
                      (SELECT s.country_geo_entity_id FROM visit_episode_country_scope s
                        WHERE s.visit_episode_id = v.id ORDER BY s.country_geo_entity_id LIMIT 1),
                      FALSE
                 FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                WHERE v.user_id = ? AND v.source <> 'DERIVED_PROPAGATION'
                  AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
            ResultSetExtractor { rs ->
                val stops = mutableListOf<TripStopFact>()
                val visits = mutableListOf<DirectVisitFact>()
                while (rs.next()) {
                    val id = rs.getString("id")
                    val entityId = rs.getString("entity_id")
                    val date = rs.getDate("on_date")?.toLocalDate()?.toKx()
                    if (rs.getBoolean("is_stop")) {
                        stops.add(TripStopFact(id, entityId, occurredOn = date))
                    } else {
                        visits.add(DirectVisitFact(id, entityId, rs.getString("selected_unit"), date))
                    }
                }
                NonFlightFootprintFacts(stops, visits, airports)
            },
            userId, userId
        ))
    }

    private fun flightAirportIds(userId: UUID): Set<String> {
        val airports = jdbc.query(
            """SELECT DISTINCT f.origin_airport_id, f.destination_airport_id
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                WHERE $FLOWN_BY_USER""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getString(2) }, userId
        )
        return buildSet { airports.forEach { (origin, destination) -> add(origin); add(destination) } }
    }

    // Only landed flights count: PLANNED/CONFIRMED candidates never imply a completed trip.
    private fun flights(userId: UUID): List<FlightSegmentFact> = jdbc.query(
        """SELECT f.activity_id, f.origin_airport_id, f.destination_airport_id,
                  COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date) AS dep_date,
                  COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) AS arr_date,
                  f.time_precision,
                  COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_at,
                  COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr_at,
                  o.mode AS override_mode
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
             LEFT JOIN flight_country_stay_override o ON o.activity_id = f.activity_id
            WHERE $FLOWN_BY_USER""".trimIndent(),
        { rs, _ -> rs.toFlight() }, userId
    )

    private fun ResultSet.toFlight() = FlightSegmentFact(
        id = getObject("activity_id", UUID::class.java).toString(),
        departureAirportId = getObject("origin_airport_id", UUID::class.java).toString(),
        arrivalAirportId = getObject("destination_airport_id", UUID::class.java).toString(),
        precision = if (getString("time_precision") == "DATE_ONLY") FlightPrecision.DATE_ONLY else FlightPrecision.TIMED,
        departLocalDate = getDate("dep_date").toLocalDate().toKx(),
        arriveLocalDate = getDate("arr_date").toLocalDate().toKx(),
        departUtcMs = getTimestamp("dep_at")?.time,
        arriveUtcMs = getTimestamp("arr_at")?.time,
        landingOverride = getString("override_mode")?.let { LandingOverride.valueOf(it) },
    )

    private fun achievements(userId: UUID): List<AchievementVisitFact> = jdbc.query(
        """SELECT id, parent_geo_entity_id, observed_on
             FROM attraction_achievement_confirmation
            WHERE user_id = ? AND revoked_at IS NULL""".trimIndent(),
        { rs, _ -> AchievementVisitFact(rs.getString("id"), rs.getString("parent_geo_entity_id"), rs.getDate("observed_on")?.toLocalDate()?.toKx()) },
        userId
    )

    override fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel> {
        val labels = HashMap<String, SourceLabel>()
        val ids = factIds.map(UUID::fromString).toTypedArray()
        jdbc.query(
            """SELECT s.id, t.id AS trip_id, t.title FROM road_trip_city_stop s
                 JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
                WHERE s.user_id = ? AND s.id = ANY(?)""".trimIndent(),
            { rs, _ -> labels[rs.getString("id")] = SourceLabel(rs.getString("trip_id"), rs.getString("title"), isTrip = true) },
            userId, ids
        )
        jdbc.query(
            """SELECT v.id, g.canonical_name FROM visit_episode v JOIN geo_entity g ON g.id = v.geo_entity_id
                WHERE v.user_id = ? AND v.id = ANY(?)""".trimIndent(),
            { rs, _ -> labels[rs.getString("id")] = SourceLabel(rs.getString("id"), rs.getString("canonical_name"), isTrip = false) },
            userId, ids
        )
        return labels
    }

    override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> = jdbc.query(
        """WITH RECURSIVE footprint_nodes AS (
               SELECT 0 AS depth, node.*
                 FROM unnest(?::uuid[]) requested(entity_id)
                 CROSS JOIN LATERAL ($FOOTPRINT_NODE_SQL) node
               UNION
               SELECT previous.depth + 1, node.*
                 FROM footprint_nodes previous
                 CROSS JOIN LATERAL unnest(array_append(previous.units, previous.city_id)) requested(entity_id)
                 CROSS JOIN LATERAL ($FOOTPRINT_NODE_SQL) node
                WHERE previous.depth < 2
           )
           SELECT n.id, n.entity_type, n.city_id, n.units,
                  EXISTS(SELECT 1 FROM geo_entity_country_category gc
                          JOIN country_category c ON c.category_code = gc.category_code
                          LEFT JOIN user_country_category_preference p ON p.category_code = c.category_code AND p.user_id = ?
                         WHERE gc.geo_entity_id = n.id AND COALESCE(p.included, c.default_included)) AS counted
             FROM (SELECT DISTINCT ON (id) id, entity_type, city_id, units
                     FROM footprint_nodes ORDER BY id, depth) n""".trimIndent(),
        { rs, _ ->
            GeoNode(
                id = rs.getString("id"),
                type = GeoType.valueOf(rs.getString("entity_type")),
                withinCityId = rs.getString("city_id"),
                territorialUnitIds = (rs.getArray("units").array as Array<*>).map { it.toString() },
                countsAsCountry = rs.getBoolean("counted"),
            )
        }, entityIds.map(UUID::fromString).toTypedArray(), userId
    ).associateBy { it.id }

    private fun java.time.LocalDate.toKx() = LocalDate(year, monthValue, dayOfMonth)
}

private const val FLOWN_BY_USER = "f.user_id = ? AND a.status = 'COMPLETED' AND a.deleted_at IS NULL"


// A root and its ancestors are read through primary-key and child-relationship lookups at each hop.
private const val FOOTPRINT_NODE_SQL = """
    SELECT e.id, e.entity_type,
           (SELECT r.parent_geo_entity_id
              FROM geo_entity_relationship r
             WHERE r.child_geo_entity_id = e.id AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
             LIMIT 1) AS city_id,
           CASE WHEN e.entity_type = 'AIRPORT' AND cardinality(own.units) = 0 AND airport.country_geo_entity_id IS NOT NULL
                THEN ARRAY[airport.country_geo_entity_id]
                ELSE own.units END AS units
      FROM geo_entity e
      LEFT JOIN airport_detail airport ON airport.geo_entity_id = e.id
      CROSS JOIN LATERAL (
          SELECT ARRAY(SELECT DISTINCT r.parent_geo_entity_id
                         FROM geo_entity_relationship r
                         JOIN geo_entity p ON p.id = r.parent_geo_entity_id AND p.entity_type = 'TERRITORIAL_UNIT'
                        WHERE r.child_geo_entity_id = e.id AND r.relationship_type <> 'WITHIN_CITY_BOUNDARY'
                        ORDER BY r.parent_geo_entity_id) AS units
      ) own
     WHERE e.id = requested.entity_id
     OFFSET 0
"""
