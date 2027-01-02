package io.tripventory.footprint.infrastructure.jdbc

import io.tripventory.footprint.application.DescribedEntity
import io.tripventory.footprint.application.DescribedEvidenceSource
import io.tripventory.footprint.application.NonFlightFootprintFacts
import io.tripventory.footprint.application.UserFootprintFacts
import io.tripventory.footprint.application.SourceLabel
import io.tripventory.footprint.application.UserFootprintRepository
import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.domain.footprint.AchievementVisitFact
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.footprint.FlightPrecision
import io.tripventory.shared.domain.footprint.FlightSegmentFact
import io.tripventory.shared.domain.footprint.FootprintPolicy
import io.tripventory.shared.domain.footprint.GeoNode
import io.tripventory.shared.domain.footprint.GeoType
import io.tripventory.shared.domain.footprint.LandingOverride
import io.tripventory.shared.domain.footprint.TripStopFact
import io.tripventory.visits.domain.recordedSpan
import kotlinx.datetime.LocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class JdbcUserFootprintRepository(private val jdbc: JdbcTemplate) : UserFootprintRepository {

    override fun loadFacts(userId: UUID): UserFootprintFacts = facts(userId, regional = false)

    override fun loadAnalyticsNonFlightFacts(userId: UUID): UserFootprintFacts = UserFootprintFacts(
        flights = emptyList(), stops = stops(userId), visits = visits(userId), achievements = achievements(userId),
        transitThresholdMinutes = FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES,
    )

    override fun loadRegionalFacts(userId: UUID): UserFootprintFacts = facts(userId, regional = true)

    private fun facts(userId: UUID, regional: Boolean): UserFootprintFacts {
        val unknownArrivals = hashSetOf<String>()
        val flights = flights(userId, regional, unknownArrivals)
        return UserFootprintFacts(
            flights = flights,
            stops = stops(userId, regional = regional),
            visits = visits(userId, regional = regional),
            achievements = achievements(userId),
            transitThresholdMinutes = jdbc.query(
                "SELECT transit_threshold_minutes FROM user_country_counting_options WHERE user_id = ?",
                { rs, _ -> rs.getInt(1) }, userId
            ).firstOrNull() ?: FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES,
            unknownArrivalFlightIds = unknownArrivals,
        )
    }

    override fun loadFactsAbout(userId: UUID, entityIds: Set<String>): UserFootprintFacts {
        val subjects = entityIds.map(UUID::fromString).toTypedArray()
        return UserFootprintFacts(
            flights = emptyList(), stops = stops(userId, subjects),
            visits = visits(userId, subjects), achievements = achievements(userId, subjects),
            transitThresholdMinutes = FootprintPolicy.DEFAULT_TRANSIT_THRESHOLD_MINUTES
        )
    }

    override fun loadNonFlightFacts(userId: UUID, airportIds: Set<String>?): NonFlightFootprintFacts =
        NonFlightFootprintFacts(stops(userId), visits(userId), airportIds ?: flightAirportIds(userId))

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
    // A diversion with no verified endpoint is still onward context, never regional evidence
    // for the scheduled destination. Leave the established general footprint fallback intact.
    private fun flights(userId: UUID, regional: Boolean, unknownArrivals: MutableSet<String>): List<FlightSegmentFact> = jdbc.query(
        """SELECT f.activity_id, f.origin_airport_id, 
                  CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END AS destination_airport_id,
                  f.flight_status, f.actual_destination_airport_id,
                  COALESCE(f.actual_departure_local::date, f.scheduled_departure_local::date, f.scheduled_departure_date, f.departure_span_start) AS dep_date,
                  COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date, f.departure_span_end) AS arr_date,
                  f.time_precision,
                  COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep_at,
                  COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr_at,
                  o.mode AS override_mode
             FROM flight_activity f
             JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
             LEFT JOIN flight_country_stay_override o ON o.activity_id = f.activity_id AND o.user_id = f.user_id
            WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED', 'DIVERTED', 'PLANNED') AND $ACTIVE_ACTIVITY
              AND (NOT ? OR a.status = 'COMPLETED' OR (f.flight_status = 'PLANNED' AND a.status = 'PLANNED'))""".trimIndent(),
        { rs, _ ->
            val flight = rs.toFlight(regional)
            if (rs.getString("flight_status") == "DIVERTED" && rs.getObject("actual_destination_airport_id") == null)
                unknownArrivals.add(flight.id)
            flight
        }, userId, regional
    )

    private fun ResultSet.toFlight(regional: Boolean) = FlightSegmentFact(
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
        contextOnly = getString("flight_status") == "PLANNED" ||
            (regional && getString("flight_status") == "DIVERTED" && getObject("actual_destination_airport_id") == null),
    )

    private fun stops(userId: UUID, targets: Array<UUID>? = null, regional: Boolean = false): List<TripStopFact> = jdbc.query(
        """SELECT s.id, s.city_geo_entity_id, s.visit_geo_entity_id, s.road_trip_id,
                    COALESCE(s.arrival_on, s.departure_on, t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date) AS on_date,
                    t.travel_mode, prev.id AS previous_stop_id,
                    s.arrival_on AS stop_starts_on, s.departure_on AS stop_ends_on,
                    t.starts_on AS trip_starts_on, t.ends_on AS trip_ends_on
             FROM road_trip_city_stop s
             JOIN geo_entity c ON c.id = s.city_geo_entity_id AND c.entity_type IN ('CITY', 'ATTRACTION')
             JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
             JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                  ${if (regional) "AND a.status = 'COMPLETED'" else ""}
             LEFT JOIN road_trip_city_stop prev ON prev.road_trip_id = s.road_trip_id AND prev.user_id = s.user_id
                    AND prev.ordinal = s.ordinal - 1 AND NOT prev.is_transit
            WHERE s.user_id = ? AND NOT s.is_transit AND t.status = 'COMPLETED' AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
              AND (?::uuid[] IS NULL OR s.visit_geo_entity_id = ANY(?::uuid[])
                   OR (c.entity_type = 'ATTRACTION' AND s.city_geo_entity_id = ANY(?::uuid[])))""".trimIndent(),
        { rs, _ -> TripStopFact(rs.getString("id"), rs.getString("city_geo_entity_id"), occurredOn = rs.getDate("on_date")?.toLocalDate()?.toKx(),
            travelMode = io.tripventory.shared.domain.TravelMode.entries.firstOrNull { it.name == rs.getString("travel_mode") },
            previousStopId = rs.getString("previous_stop_id"), visitEntityId = rs.getString("visit_geo_entity_id"),
            stopStartsOn = rs.getDate("stop_starts_on")?.toLocalDate()?.toKx(),
            stopEndsOn = rs.getDate("stop_ends_on")?.toLocalDate()?.toKx(),
            tripStartsOn = rs.getDate("trip_starts_on")?.toLocalDate()?.toKx(),
            tripEndsOn = rs.getDate("trip_ends_on")?.toLocalDate()?.toKx(),
            roadTripId = rs.getString("road_trip_id")) }, userId, targets, targets, targets
    )

    // Legacy synthetic rows are excluded: a derived visit is never a fact (RV-01).
    private fun visits(userId: UUID, subjects: Array<UUID>? = null, regional: Boolean = false): List<DirectVisitFact> {
        // A legacy java.sql.Date may depend on the JVM's local calendar around a
        // skipped civil day. Keep that decoder for time zones with transitions.
        val useEpochDay = java.time.ZoneId.systemDefault().rules.isFixedOffset
        return jdbc.query(
            """SELECT v.id, v.geo_entity_id, v.starts_on, v.ends_on,
                      ${footprintVisitEpochDaySql("starts_on")} AS starts_epoch_day,
                      ${footprintVisitEpochDaySql("ends_on")} AS ends_epoch_day,
                      v.date_precision, v.date_semantics, v.source,
                      (SELECT string_agg(s.country_geo_entity_id::text, ',' ORDER BY s.country_geo_entity_id)
                         FROM visit_episode_country_scope s WHERE s.visit_episode_id = v.id) AS selected_units
                 FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                WHERE v.user_id = ? AND v.source <> 'DERIVED_PROPAGATION'
                  AND $ACTIVE_ACTIVITY AND (NOT ? OR a.status = 'COMPLETED')
                  AND (?::uuid[] IS NULL OR v.geo_entity_id = ANY(?::uuid[]))""".trimIndent(),
            { rs, _ ->
                val selected = rs.getString("selected_units")?.split(',').orEmpty()
                val starts = rs.footprintVisitDate("starts_on", "starts_epoch_day", useEpochDay)
                val ends = rs.footprintVisitDate("ends_on", "ends_epoch_day", useEpochDay)
                val precision = rs.getString("date_precision")
                val quarterKnown = starts != null && when (precision) {
                    "EXACT_DAY", "MONTH" -> true
                    "DATE_RANGE" -> ends != null && starts.year == ends.year && (starts.monthValue - 1) / 3 == (ends.monthValue - 1) / 3
                    else -> false
                }
                DirectVisitFact(
                    rs.getString("id"), rs.getString("geo_entity_id"), selected.firstOrNull(), starts?.toKx(),
                    additionalTerritorialUnitIds = selected.drop(1), quarterKnown = quarterKnown,
                    recordedSpan = recordedSpan(precision, starts, ends),
                    endsOn = ends?.toKx(), precision = precision,
                    dateSemantics = rs.getString("date_semantics"), visitSource = rs.getString("source"),
                )
            }, userId, regional, subjects, subjects
        )
    }

    private fun achievements(userId: UUID, subjects: Array<UUID>? = null): List<AchievementVisitFact> = jdbc.query(
        """SELECT id, parent_geo_entity_id, observed_on, slug
             FROM effective_attraction_achievement_confirmation
            WHERE user_id = ? AND revoked_at IS NULL AND (?::uuid[] IS NULL OR parent_geo_entity_id = ANY(?::uuid[]))""".trimIndent(),
        { rs, _ -> AchievementVisitFact(rs.getString("id"), rs.getString("parent_geo_entity_id"), rs.getDate("observed_on")?.toLocalDate()?.toKx(), rs.getString("slug")) },
        userId, subjects, subjects
    )

    override fun describeSources(userId: UUID, factIds: Set<String>): Map<String, SourceLabel> {
        if (factIds.isEmpty()) return emptyMap()
        val labels = HashMap<String, SourceLabel>()
        val ids = factIds.mapNotNull { runCatching { UUID.fromString(it) }.getOrNull() }.toTypedArray()
        if (ids.isEmpty()) return emptyMap()
        jdbc.query(
            """SELECT s.id, t.id AS trip_id, t.title FROM road_trip_city_stop s
                 JOIN geo_entity c ON c.id = s.city_geo_entity_id AND c.entity_type IN ('CITY', 'ATTRACTION')
                 JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
                 JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                WHERE s.user_id = ? AND s.id = ANY(?::uuid[]) AND NOT s.is_transit AND t.status = 'COMPLETED' AND $ACTIVE_ACTIVITY""".trimIndent(),
            { rs, _ -> labels[rs.getString("id")] = SourceLabel(rs.getString("trip_id"), rs.getString("title"), isTrip = true) },
            userId, ids
        )
        jdbc.query(
            """SELECT v.id, g.canonical_name FROM visit_episode v
                 JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                 JOIN geo_entity g ON g.id = v.geo_entity_id
                WHERE v.user_id = ? AND v.id = ANY(?::uuid[]) AND v.source <> 'DERIVED_PROPAGATION' AND $ACTIVE_ACTIVITY""".trimIndent(),
            { rs, _ -> labels[rs.getString("id")] = SourceLabel(rs.getString("id"), rs.getString("canonical_name"), isTrip = false) },
            userId, ids
        )
        return labels
    }

    override fun describeEvidenceSources(
        userId: UUID,
        requests: Map<EvidenceSourceKind, Set<String>>,
        languageTag: String,
    ): Map<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource> {
        val result = HashMap<Pair<EvidenceSourceKind, String>, DescribedEvidenceSource>()
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)

        val flightIds = requests[EvidenceSourceKind.FLIGHT].orEmpty().mapNotNull(::parseUuidOrNull).toTypedArray()
        if (flightIds.isNotEmpty()) {
            jdbc.query(
                """SELECT f.activity_id, f.flight_number, f.flight_status, f.time_precision,
                          COALESCE(origin.current_iata_code, oge.canonical_name) AS origin_code,
                          COALESCE(dest.current_iata_code, dge.canonical_name) AS dest_code,
                          o.mode AS override_mode
                     FROM flight_activity f
                     JOIN activity a ON a.id = f.activity_id AND a.user_id = f.user_id
                     JOIN geo_entity oge ON oge.id = f.origin_airport_id
                     LEFT JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
                     JOIN geo_entity dge ON dge.id = CASE WHEN f.flight_status = 'DIVERTED' THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
                     LEFT JOIN airport_detail dest ON dest.geo_entity_id = dge.id
                     LEFT JOIN flight_country_stay_override o ON o.activity_id = f.activity_id AND o.user_id = f.user_id
                    WHERE f.user_id = ? AND f.activity_id = ANY(?::uuid[])
                      AND f.flight_status IN ('COMPLETED', 'DIVERTED')
                      AND $ACTIVE_ACTIVITY""".trimIndent(),
                { rs, _ ->
                    val id = rs.getObject("activity_id", UUID::class.java).toString()
                    val number = rs.getString("flight_number")?.trim()?.takeIf { it.isNotEmpty() }
                    val route = "${rs.getString("origin_code")} → ${rs.getString("dest_code")}"
                    val title = number ?: route
                    val subtitle = if (number != null) route else null
                    val authority = when {
                        rs.getString("override_mode") != null -> "LANDING_OVERRIDE"
                        rs.getString("flight_status") == "DIVERTED" -> "DIVERTED_FLIGHT"
                        else -> "USER_FLIGHT"
                    }
                    val precision = when (rs.getString("time_precision")) {
                        "MONTH" -> "MONTH"
                        "YEAR" -> "YEAR"
                        "DATE_ONLY" -> "DATE_ONLY"
                        else -> "TIMED"
                    }
                    result[EvidenceSourceKind.FLIGHT to id] = DescribedEvidenceSource(
                        sourceKind = EvidenceSourceKind.FLIGHT,
                        sourceId = id,
                        title = title,
                        subtitle = subtitle,
                        authority = authority,
                        precision = precision,
                        occurredOn = null, // Resolved from the endpoint chain.
                        endedOn = null,
                        targetKind = "FLIGHT",
                        targetId = id,
                    )
                },
                userId, flightIds
            )
        }

        val stopIds = requests[EvidenceSourceKind.TRIP_STOP].orEmpty().mapNotNull(::parseUuidOrNull).toTypedArray()
        if (stopIds.isNotEmpty()) {
            jdbc.query(
                """SELECT s.id, t.id AS trip_id, t.title,
                          COALESCE(local_city.name, c.canonical_name) AS city_name,
                          s.arrival_on, s.departure_on, t.starts_on, (t.started_at AT TIME ZONE 'UTC')::date AS started_date
                     FROM road_trip_city_stop s
                     JOIN geo_entity c ON c.id = s.city_geo_entity_id AND c.entity_type IN ('CITY', 'ATTRACTION')
                     JOIN road_trip_entry t ON t.id = s.road_trip_id AND t.user_id = s.user_id
                     JOIN activity a ON a.id = t.activity_id AND a.user_id = t.user_id
                     LEFT JOIN LATERAL (
                         SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = c.id AND lower(n.language_tag) IN (?, ?, 'en')
                          ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                   n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                     ) local_city ON TRUE
                    WHERE s.user_id = ? AND s.id = ANY(?::uuid[])
                      AND NOT s.is_transit AND t.status = 'COMPLETED'
                      AND $ACTIVE_ACTIVITY""".trimIndent(),
                { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java).toString()
                    val tripId = rs.getObject("trip_id", UUID::class.java).toString()
                    val arrival = rs.getDate("arrival_on")?.toLocalDate()?.toString()
                    val departure = rs.getDate("departure_on")?.toLocalDate()?.toString()
                    val starts = rs.getDate("starts_on")?.toLocalDate()?.toString()
                    val started = rs.getDate("started_date")?.toLocalDate()?.toString()
                    val occurredOn = arrival ?: departure ?: starts ?: started
                    val endedOn = departure?.takeIf { it != occurredOn }
                    val precision = when {
                        occurredOn == null -> "UNDATED"
                        endedOn != null -> "DATE_RANGE"
                        else -> "EXACT_DAY"
                    }
                    result[EvidenceSourceKind.TRIP_STOP to id] = DescribedEvidenceSource(
                        sourceKind = EvidenceSourceKind.TRIP_STOP,
                        sourceId = id,
                        title = rs.getString("title"),
                        subtitle = rs.getString("city_name"),
                        authority = "COMPLETED_TRIP",
                        precision = precision,
                        occurredOn = occurredOn,
                        endedOn = endedOn,
                        targetKind = "TRIP",
                        targetId = tripId,
                    )
                },
                language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId, stopIds
            )
        }

        val visitIds = requests[EvidenceSourceKind.DIRECT_VISIT].orEmpty().mapNotNull(::parseUuidOrNull).toTypedArray()
        if (visitIds.isNotEmpty()) {
            jdbc.query(
                """SELECT v.id, v.geo_entity_id, v.starts_on, v.ends_on, v.date_precision, v.source,
                          COALESCE(local_name.name, g.canonical_name) AS place_name
                     FROM visit_episode v
                     JOIN activity a ON a.id = v.activity_id AND a.user_id = v.user_id
                     JOIN geo_entity g ON g.id = v.geo_entity_id
                     LEFT JOIN LATERAL (
                         SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = g.id AND lower(n.language_tag) IN (?, ?, 'en')
                          ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                   n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                     ) local_name ON TRUE
                    WHERE v.user_id = ? AND v.id = ANY(?::uuid[])
                      AND v.source <> 'DERIVED_PROPAGATION'
                      AND $ACTIVE_ACTIVITY""".trimIndent(),
                { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java).toString()
                    val entityId = rs.getObject("geo_entity_id", UUID::class.java).toString()
                    val starts = rs.getDate("starts_on")?.toLocalDate()?.toString()
                    val ends = rs.getDate("ends_on")?.toLocalDate()?.toString()?.takeIf { it != starts }
                    val rawPrecision = rs.getString("date_precision")?.takeIf { it.isNotBlank() }
                    val precision = when {
                        starts == null -> "UNDATED"
                        rawPrecision != null -> rawPrecision
                        ends != null -> "DATE_RANGE"
                        else -> "EXACT_DAY"
                    }
                    val authority = rs.getString("source")?.takeIf { it.isNotBlank() } ?: "USER_VISIT"
                    result[EvidenceSourceKind.DIRECT_VISIT to id] = DescribedEvidenceSource(
                        sourceKind = EvidenceSourceKind.DIRECT_VISIT,
                        sourceId = id,
                        title = rs.getString("place_name"),
                        subtitle = null,
                        authority = authority,
                        precision = precision,
                        occurredOn = starts,
                        endedOn = ends,
                        targetKind = "VISIT",
                        targetId = id,
                        targetEntityId = entityId,
                    )
                },
                language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId, visitIds
            )
        }

        val achievementIds = requests[EvidenceSourceKind.ATTRACTION_ACHIEVEMENT].orEmpty().mapNotNull(::parseUuidOrNull).toTypedArray()
        if (achievementIds.isNotEmpty()) {
            jdbc.query(
                """SELECT c.id, c.parent_geo_entity_id, c.observed_on, c.slug,
                          COALESCE(local_name.name, g.canonical_name) AS place_name
                     FROM effective_attraction_achievement_confirmation c
                     JOIN geo_entity g ON g.id = c.parent_geo_entity_id
                     LEFT JOIN LATERAL (
                         SELECT n.name FROM geo_entity_name n
                          WHERE n.geo_entity_id = g.id AND lower(n.language_tag) IN (?, ?, 'en')
                          ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                   n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                     ) local_name ON TRUE
                    WHERE c.user_id = ? AND c.id = ANY(?::uuid[])
                      AND c.revoked_at IS NULL""".trimIndent(),
                { rs, _ ->
                    val id = rs.getObject("id", UUID::class.java).toString()
                    val parentId = rs.getObject("parent_geo_entity_id", UUID::class.java).toString()
                    val observedOn = rs.getDate("observed_on")?.toLocalDate()?.toString()
                    val slug = rs.getString("slug")
                    result[EvidenceSourceKind.ATTRACTION_ACHIEVEMENT to id] = DescribedEvidenceSource(
                        sourceKind = EvidenceSourceKind.ATTRACTION_ACHIEVEMENT,
                        sourceId = id,
                        title = rs.getString("place_name"),
                        subtitle = slug,
                        authority = "ACHIEVEMENT_CONFIRMATION",
                        precision = if (observedOn != null) "EXACT_DAY" else "UNDATED",
                        occurredOn = observedOn,
                        endedOn = null,
                        targetKind = "ATTRACTION_CHECKLIST",
                        targetId = id,
                        targetEntityId = parentId,
                        checklistSlug = slug,
                    )
                },
                language.exactTag, language.baseTag, language.exactTag, language.baseTag, userId, achievementIds
            )
        }

        return result
    }

    override fun describeEntities(entityIds: Set<String>, languageTag: String): Map<String, DescribedEntity> {
        val ids = entityIds.mapNotNull(::parseUuidOrNull).toTypedArray()
        if (ids.isEmpty()) return emptyMap()
        val language = LanguagePreferences.fromAcceptLanguage(languageTag)
        val entities = HashMap<String, DescribedEntity>()
        jdbc.query(
            """SELECT e.id, e.entity_type, COALESCE(local_name.name, e.canonical_name) AS display_name
                 FROM geo_entity e
                 LEFT JOIN LATERAL (
                     SELECT n.name FROM geo_entity_name n
                      WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                      ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                               n.is_preferred_name DESC, n.name_type, n.name LIMIT 1
                 ) local_name ON TRUE
                WHERE e.id = ANY(?::uuid[])""".trimIndent(),
            { rs, _ ->
                val id = rs.getObject("id", UUID::class.java).toString()
                entities[id] = DescribedEntity(id, rs.getString("entity_type"), rs.getString("display_name"))
            },
            language.exactTag, language.baseTag, language.exactTag, language.baseTag, ids
        )
        return entities
    }

    private fun parseUuidOrNull(raw: String): UUID? = runCatching { UUID.fromString(raw) }.getOrNull()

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

/** Bound the numeric projection to ordinary modern dates. Keep the original DATE column
 * for null, BC, out-of-range and infinity values; no dates are inferred or normalized here. */
internal fun footprintVisitEpochDaySql(column: String): String {
    require(column == "starts_on" || column == "ends_on")
    return "CASE WHEN v.$column BETWEEN DATE '1900-01-01' AND DATE '2200-12-31' " +
        "THEN v.$column - DATE '1970-01-01' END"
}

internal fun ResultSet.footprintVisitDate(column: String, epochDayColumn: String, useEpochDay: Boolean): java.time.LocalDate? {
    if (useEpochDay) {
        val epochDay = getLong(epochDayColumn)
        if (!wasNull()) return java.time.LocalDate.ofEpochDay(epochDay)
    }
    return getDate(column)?.toLocalDate()
}

private const val ACTIVE_ACTIVITY = "a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'"
