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
import io.tripventory.shared.mappamundi.MappaEpisode
import io.tripventory.visits.domain.VisitDatePrecision
import io.tripventory.visits.domain.VisitDateSemantics
import io.tripventory.visits.domain.VisitEpisode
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

    override fun loadFactsAbout(userId: UUID, entityIds: Set<String>): UserFootprintFacts {
        val subjects = entityIds.map(UUID::fromString).toTypedArray()
        return UserFootprintFacts(
            flights = emptyList(), stops = stops(userId, subjects),
            visits = visits(userId, subjects), achievements = achievements(userId, subjects),
            transitThresholdMinutes = FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES
        )
    }

    override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?): NonFlightFootprintFacts {
        val episodes = mutableMapOf<String, MappaEpisode>()
        return NonFlightFootprintFacts(
            stops(userId, episodes = episodes), visits(userId, episodes = episodes),
            airportIds ?: flightAirportIds(userId), episodes
        )
    }

    private fun flightAirportIds(userId: UUID): Set<String> {
        val airports = jdbc.query(
            """SELECT DISTINCT f.origin_airport_id, CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
                 FROM flight_activity f
                 JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED', 'DIVERTED') AND $ACTIVE_ACTIVITY""".trimIndent(),
            { rs, _ -> rs.getString(1) to rs.getString(2) }, userId
        )
        return buildSet { airports.forEach { (origin, destination) -> add(origin); add(destination) } }
    }

    // Landed COMPLETED/DIVERTED flights count at their actual endpoint. PLANNED flights are onward context only (TV-325):
    // they can turn a landing into transit but never imply a trip. UNCONFIRMED and CANCELLED flights are ignored.
    private fun flights(userId: UUID): List<FlightSegmentFact> = jdbc.query(
        """SELECT f.activity_id, f.origin_airport_id, 
                  CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END AS destination_airport_id,
                  f.flight_status,
                  COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) AS dep_date,
                  COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date, f.departure_span_end) AS arr_date,
                  f.time_precision,
                  COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_at,
                  COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr_at,
                  o.mode AS override_mode
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
             LEFT JOIN flight_country_stay_override o ON o.activity_id = f.activity_id
            WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED', 'DIVERTED', 'PLANNED') AND $ACTIVE_ACTIVITY""".trimIndent(),
        { rs, _ -> rs.toFlight() }, userId
    )

    private fun ResultSet.toFlight() = FlightSegmentFact(
        id = getObject("activity_id", UUID::class.java).toString(),
        departureAirportId = getObject("origin_airport_id", UUID::class.java).toString(),
        arrivalAirportId = getObject("destination_airport_id", UUID::class.java).toString(),
        precision = when (getString("time_precision")) {
            "MONTH" -> FlightPrecision.MONTH
            "YEAR" -> FlightPrecision.YEAR
            "DATE_ONLY" -> FlightPrecision.DATE_ONLY
            else -> FlightPrecision.TIMED
        },
        departLocalDate = getDate("dep_date").toLocalDate().toKx(),
        arriveLocalDate = getDate("arr_date").toLocalDate().toKx(),
        departUtcMs = getTimestamp("dep_at")?.time,
        arriveUtcMs = getTimestamp("arr_at")?.time,
        landingOverride = getString("override_mode")?.let { LandingOverride.valueOf(it) },
        contextOnly = getString("flight_status") == "PLANNED",
    )

    private fun stops(
        userId: UUID, targets: Array<UUID>? = null, episodes: MutableMap<String, MappaEpisode>? = null,
    ): List<TripStopFact> = readStopRows(
        episodes,
        """SELECT s.id, s.city_geo_entity_id, s.visit_geo_entity_id, COALESCE(s.arrival_on, s.departure_on, t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date) AS on_date,
                    s.arrival_on, s.departure_on, t.travel_mode, prev.id AS previous_stop_id
             FROM road_trip_city_stop s
             JOIN geo_entity c ON c.id = s.city_geo_entity_id AND c.entity_type = 'CITY'
             JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
             JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
             LEFT JOIN road_trip_city_stop prev ON prev.road_trip_id = s.road_trip_id AND prev.user_id = s.user_id
                    AND prev.ordinal = s.ordinal - 1 AND NOT prev.is_transit
            WHERE s.user_id = ? AND NOT s.is_transit AND t.status = 'COMPLETED' AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
              AND (?::uuid[] IS NULL OR s.visit_geo_entity_id = ANY(?::uuid[]))""".trimIndent(),
        { rs, _ -> TripStopFact(rs.getString("id"), rs.getString("city_geo_entity_id"), occurredOn = rs.getDate("on_date")?.toLocalDate()?.toKx(),
            travelMode = io.tripventory.shared.domain.TravelMode.entries.firstOrNull { it.name == rs.getString("travel_mode") },
            previousStopId = rs.getString("previous_stop_id"), visitEntityId = rs.getString("visit_geo_entity_id")) }, userId, targets, targets
    )

    /** Add the map's explicit interval to the same stop read, independently of the
     * fact mapper and its trip-date fallback. Only the lifetime projection consumes it. */
    private fun readStopRows(
        episodes: MutableMap<String, MappaEpisode>?,
        sql: String,
        fact: (ResultSet, Int) -> TripStopFact,
        vararg args: Any?,
    ): List<TripStopFact> = jdbc.query(sql, { rs, index ->
        val stop = fact(rs, index)
        if (episodes != null) {
            val arrival = rs.getDate("arrival_on")?.toLocalDate()?.toKx()
            val departure = rs.getDate("departure_on")?.toLocalDate()?.toKx()
            episodes[stop.id] = MappaEpisode((arrival ?: departure)?.year, arrival, departure)
        }
        stop
    }, *args)

    // Legacy synthetic rows are excluded: a derived visit is never a fact (RV-01).
    private fun visits(
        userId: UUID, subjects: Array<UUID>? = null, episodes: MutableMap<String, MappaEpisode>? = null,
    ): List<DirectVisitFact> = jdbc.query(
        """SELECT v.id, v.geo_entity_id, v.starts_on, v.ends_on, v.date_precision, v.date_semantics,
                  ARRAY(SELECT s.country_geo_entity_id::text FROM visit_episode_country_scope s
                         WHERE s.visit_episode_id = v.id ORDER BY s.country_geo_entity_id) AS selected_units
             FROM visit_episode v
             JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
            WHERE v.user_id = ? AND v.source <> 'DERIVED_PROPAGATION'
              AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
              AND (?::uuid[] IS NULL OR v.geo_entity_id = ANY(?::uuid[]))""".trimIndent(),
        { rs, _ ->
            val selected = (rs.getArray("selected_units").array as Array<*>).map { it.toString() }
            val starts = rs.getDate("starts_on")?.toLocalDate()
            val ends = rs.getDate("ends_on")?.toLocalDate()
            val id = rs.getString("id")
            val start = starts?.toKx()
            if (episodes != null) {
                // A legacy or story visit can carry UNSPECIFIED or WINDOW even when
                // its only possible date is one exact day. Wider windows prove no duration.
                val through = when (VisitDatePrecision.valueOf(rs.getString("date_precision"))) {
                    VisitDatePrecision.EXACT_DAY -> start
                    VisitDatePrecision.DATE_RANGE -> {
                        val semantics = rs.getString("date_semantics")?.let(VisitDateSemantics::valueOf)
                            ?: VisitEpisode.defaultSemantics(VisitDatePrecision.DATE_RANGE)
                        if (semantics == VisitDateSemantics.DURATION) ends?.toKx() else null
                    }
                    else -> null
                }
                episodes[id] = MappaEpisode(start?.year, start, through)
            }
            val quarterKnown = starts != null && when (rs.getString("date_precision")) {
                "EXACT_DAY", "MONTH" -> true
                "DATE_RANGE" -> ends != null && starts.year == ends.year && (starts.monthValue - 1) / 3 == (ends.monthValue - 1) / 3
                else -> false
            }
            DirectVisitFact(
                id, rs.getString("geo_entity_id"), selected.firstOrNull(), start,
                additionalTerritorialUnitIds = selected.drop(1), quarterKnown = quarterKnown
            )
        }, userId, subjects, subjects
    )

    private fun achievements(userId: UUID, subjects: Array<UUID>? = null): List<AchievementVisitFact> = jdbc.query(
        """SELECT id, parent_geo_entity_id, observed_on, slug
             FROM effective_attraction_achievement_confirmation
            WHERE user_id = ? AND revoked_at IS NULL AND (?::uuid[] IS NULL OR parent_geo_entity_id = ANY(?::uuid[]))""".trimIndent(),
        { rs, _ -> AchievementVisitFact(rs.getString("id"), rs.getString("parent_geo_entity_id"), rs.getDate("observed_on")?.toLocalDate()?.toKx(), rs.getString("slug")) },
        userId, subjects, subjects
    )

    override fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel> {
        val labels = HashMap<String, SourceLabel>()
        val ids = factIds.map(UUID::fromString).toTypedArray()
        jdbc.query(
            """SELECT s.id, t.id AS trip_id, t.title FROM road_trip_city_stop s
                 JOIN geo_entity c ON c.id = s.city_geo_entity_id AND c.entity_type = 'CITY'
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

    private fun loadLevel(userId: UUID, ids: List<UUID>): Map<String, GeoNode> = jdbc.query(
        """SELECT e.id, e.entity_type, airport.country_geo_entity_id,
                  (SELECT r.parent_geo_entity_id
                     FROM geo_entity_relationship r
                    WHERE r.child_geo_entity_id = e.id AND r.relationship_type = 'WITHIN_CITY_BOUNDARY'
                    LIMIT 1) AS city_id,
                  ARRAY(SELECT r.parent_geo_entity_id
                          FROM geo_entity_relationship r
                          JOIN geo_entity p ON p.id = r.parent_geo_entity_id AND p.entity_type = 'TERRITORIAL_UNIT'
                         WHERE r.child_geo_entity_id = e.id AND r.relationship_type <> 'WITHIN_CITY_BOUNDARY') AS units,
                  EXISTS(SELECT 1 FROM geo_entity_country_category gc
                          JOIN country_category c ON c.category_code = gc.category_code
                          LEFT JOIN user_country_category_preference p ON p.category_code = c.category_code AND p.user_id = ?
                         WHERE gc.geo_entity_id = e.id AND COALESCE(p.included, c.default_included)) AS counted
             FROM geo_entity e
             LEFT JOIN airport_detail airport ON airport.geo_entity_id = e.id
            WHERE e.id = ANY(?)""".trimIndent(),
        { rs, _ ->
            val type = GeoType.valueOf(rs.getString("entity_type"))
            val ownUnits = (rs.getArray("units").array as Array<*>).map { it.toString() }
            val units = if (type == GeoType.AIRPORT && ownUnits.isEmpty()) {
                listOfNotNull(rs.getString("country_geo_entity_id"))
            } else ownUnits.distinct().sorted()
            GeoNode(
                id = rs.getString("id"), type = type,
                withinCityId = rs.getString("city_id"),
                territorialUnitIds = units,
                countsAsCountry = rs.getBoolean("counted"),
            )
        }, userId, ids.toTypedArray()
    ).associateBy { it.id }

    private fun java.time.LocalDate.toKx() = LocalDate(year, monthValue, dayOfMonth)
}

private const val ACTIVE_ACTIVITY = "a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'"
