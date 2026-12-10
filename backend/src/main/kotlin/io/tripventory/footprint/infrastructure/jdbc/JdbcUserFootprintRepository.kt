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
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcUserFootprintRepository(private val jdbc: JdbcTemplate) : UserFootprintRepository {

    override fun loadFacts(userId: UUID): UserFootprintFacts = UserFootprintFacts(
        flights = flights(userId),
        stops = stops(userId),
        visits = visits(userId),
        achievements = achievements(userId),
        transitThresholdMinutes = jdbc.query(
            "SELECT transit_threshold_minutes FROM user_country_counting_options WHERE user_id = ?",
            { rs, _ -> rs.getInt(1) }, userId
        ).firstOrNull() ?: FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES
    )

    override fun loadNonFlightFacts(userId: UUID): NonFlightFootprintFacts {
        val airports = jdbc.query(
            """SELECT DISTINCT f.origin_airport_id, f.destination_airport_id
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                WHERE $FLOWN_BY_USER""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getString(2) }, userId
        )
        return NonFlightFootprintFacts(
            stops(userId), visits(userId), buildSet { airports.forEach { (origin, destination) -> add(origin); add(destination) } }
        )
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

    private fun stops(userId: UUID): List<TripStopFact> = jdbc.query(
        """SELECT s.id, s.city_geo_entity_id, COALESCE(s.arrival_on, s.departure_on, t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date) AS on_date
             FROM road_trip_city_stop s
             JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
             JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
            WHERE s.user_id = ? AND NOT s.is_transit AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
        { rs, _ -> TripStopFact(rs.getString("id"), rs.getString("city_geo_entity_id"), occurredOn = rs.getDate("on_date")?.toLocalDate()?.toKx()) }, userId
    )

    // Legacy synthetic rows are excluded: a derived visit is never a fact (RV-01).
    private fun visits(userId: UUID): List<DirectVisitFact> = jdbc.query(
        """SELECT v.id, v.geo_entity_id, v.starts_on,
                  (SELECT s.country_geo_entity_id FROM visit_episode_country_scope s
                    WHERE s.visit_episode_id = v.id ORDER BY s.country_geo_entity_id LIMIT 1) AS selected_unit
             FROM visit_episode v
             JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
            WHERE v.user_id = ? AND v.source <> 'DERIVED_PROPAGATION'
              AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'""".trimIndent(),
        { rs, _ -> DirectVisitFact(rs.getString("id"), rs.getString("geo_entity_id"), rs.getString("selected_unit"), rs.getDate("starts_on")?.toLocalDate()?.toKx()) }, userId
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

    override fun loadNodes(userId: UUID, entityIds: Set<String>): Map<String, GeoNode> {
        val nodes = linkedMapOf<String, GeoNode>()
        var frontier = entityIds
        // Touched entities, then their ancestors; two hops covers city -> unit -> parent unit chains in practice.
        repeat(3) {
            val missing = frontier.filter { it !in nodes }
            if (missing.isEmpty()) return nodes
            val loaded = loadLevel(userId, missing.map(UUID::fromString))
            nodes += loaded
            frontier = loaded.values.flatMap { listOfNotNull(it.withinCityId) + it.territorialUnitIds }.toSet()
        }
        return nodes
    }

    private fun loadLevel(userId: UUID, ids: List<UUID>): Map<String, GeoNode> {
        val idArray = ids.toTypedArray()
        val edges = HashMap<UUID, MutableList<Pair<String, UUID>>>()
        jdbc.query(
            """SELECT r.child_geo_entity_id AS child, r.parent_geo_entity_id AS parent, r.relationship_type, p.entity_type
                 FROM geo_entity_relationship r JOIN geo_entity p ON p.id = r.parent_geo_entity_id
                WHERE r.child_geo_entity_id = ANY(?)""".trimIndent(),
            { rs, _ ->
                val kind = when {
                    rs.getString("relationship_type") == "WITHIN_CITY_BOUNDARY" -> "CITY"
                    rs.getString("entity_type") == "TERRITORIAL_UNIT" -> "TERRITORIAL_UNIT"
                    else -> return@query
                }
                edges.getOrPut(rs.getObject("child", UUID::class.java)) { mutableListOf() } +=
                    kind to rs.getObject("parent", UUID::class.java)
            }, idArray
        )
        val airportCountry = HashMap<UUID, UUID>()
        jdbc.query(
            "SELECT geo_entity_id, country_geo_entity_id FROM airport_detail WHERE geo_entity_id = ANY(?) AND country_geo_entity_id IS NOT NULL",
            { rs, _ -> airportCountry[rs.getObject(1, UUID::class.java)] = rs.getObject(2, UUID::class.java) }, idArray
        )
        val counted = countingUnits(userId, ids)
        return jdbc.query(
            "SELECT id, entity_type FROM geo_entity WHERE id = ANY(?)",
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java)
                val type = GeoType.valueOf(rs.getString("entity_type"))
                val own = edges[id].orEmpty()
                val units = (own.filter { it.first == "TERRITORIAL_UNIT" }.map { it.second } +
                    listOfNotNull(airportCountry[id].takeIf { type == GeoType.AIRPORT && own.none { e -> e.first == "TERRITORIAL_UNIT" } }))
                    .map(UUID::toString).distinct().sorted()
                GeoNode(
                    id = id.toString(), type = type,
                    withinCityId = own.firstOrNull { it.first == "CITY" }?.second?.toString(),
                    territorialUnitIds = units,
                    countsAsCountry = id in counted,
                )
            }, idArray
        ).associateBy { it.id }
    }

    /** Units the user's category preferences (falling back to defaults) count as countries. */
    private fun countingUnits(userId: UUID, ids: List<UUID>): Set<UUID> = jdbc.query(
        """SELECT DISTINCT gc.geo_entity_id
             FROM geo_entity_country_category gc
             JOIN country_category c ON c.category_code = gc.category_code
             LEFT JOIN user_country_category_preference p ON p.category_code = c.category_code AND p.user_id = ?
            WHERE gc.geo_entity_id = ANY(?) AND COALESCE(p.included, c.default_included)""".trimIndent(),
        { rs, _ -> rs.getObject(1, UUID::class.java) }, userId, ids.toTypedArray()
    ).toSet()

    private fun java.time.LocalDate.toKx() = LocalDate(year, monthValue, dayOfMonth)
}

private const val FLOWN_BY_USER = "f.user_id = ? AND a.status = 'COMPLETED' AND a.deleted_at IS NULL"
