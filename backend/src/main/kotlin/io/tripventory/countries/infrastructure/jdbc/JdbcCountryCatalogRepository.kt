package io.tripventory.countries.infrastructure.jdbc

import io.tripventory.countries.application.ConstituentAirportLinker
import io.tripventory.countries.application.CountryCatalogRepository
import io.tripventory.countries.application.CountryCategoryDefinition
import io.tripventory.countries.application.CountryCountingOptions
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryPopulation
import io.tripventory.countries.application.FirstTimeCountryWinner
import io.tripventory.countries.application.FirstTimeCountry
import io.tripventory.countries.application.FlightLanding
import io.tripventory.countries.application.TerritorySovereigns
import io.tripventory.countries.application.TouristArrivals
import io.tripventory.countries.application.TravelSafetyRatings
import io.tripventory.geography.api.LanguagePreferences
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import java.util.UUID

/**
 * The constituent `TERRITORIAL_UNIT` (England, Saba, Svalbard, ...) an airport of a split ISO country sits in, as the parent of its
 * `LOCATED_IN` edge from [ConstituentAirportLinker.SOURCE_CODE]; no row when the airport has none. Needs the `airport` alias in scope.
 */
private const val AIRPORT_CONSTITUENT_LATERAL = """
                         LEFT JOIN LATERAL (
                              SELECT link.parent_geo_entity_id AS constituent_id
                                FROM geo_entity_relationship link
                               WHERE link.child_geo_entity_id = airport.geo_entity_id
                                 AND link.relationship_type = 'LOCATED_IN'
                                 AND link.source_code = '${ConstituentAirportLinker.SOURCE_CODE}'
                               ORDER BY link.parent_geo_entity_id
                               LIMIT 1
                         ) constituent ON TRUE
"""

/**
 * One row per completed flight whose arrival country counts as visited: the traveller stayed (no onward flight from the same
 * airport, or the onward flight leaves at least the user's transit limit after landing). A shorter connection is transit and
 * counts nothing; planned, cancelled and deleted flights never count. A diverted flight counts where it actually landed.
 * The row is the airport's constituent unit when it has one (LHR -> England, SAB -> Saba), else its ISO country; the visited-location
 * recursion then walks constituent -> sovereign, so the sovereign counts when the split category is off and the constituent when on.
 * Binds: user id, transit limit in minutes.
 */
private const val FLIGHT_STAY_SQL = """
                       SELECT COALESCE(constituent.constituent_id, airport.country_geo_entity_id) AS geo_entity_id,
                              COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) AS visited_on,
                              'AIRPORT'::varchar AS origin_entity_type,
                              f.activity_id AS flight_id
                         FROM flight_activity f
                         JOIN activity fa ON fa.id = f.activity_id AND fa.status <> 'SOFT_DELETED' AND fa.deleted_at IS NULL
                         JOIN airport_detail airport
                           ON airport.geo_entity_id = CASE WHEN f.flight_status = 'DIVERTED'
                                  THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
                         $AIRPORT_CONSTITUENT_LATERAL
                         LEFT JOIN flight_country_stay_override stay_override ON stay_override.activity_id = f.activity_id
                         LEFT JOIN LATERAL (
                              SELECT n.origin_airport_id,
                                     COALESCE(n.actual_departure_at, n.scheduled_departure_at) AS departs_at,
                                     COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date) AS dep_date
                                FROM flight_activity n
                                JOIN activity na ON na.id = n.activity_id AND na.status <> 'SOFT_DELETED' AND na.deleted_at IS NULL
                               WHERE n.user_id = f.user_id AND n.activity_id <> f.activity_id
                                 AND n.flight_status IN ('COMPLETED','DIVERTED','PLANNED')
                                 AND CASE WHEN COALESCE(n.actual_departure_at, n.scheduled_departure_at) IS NOT NULL AND COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) IS NOT NULL
                                   THEN COALESCE(n.actual_departure_at, n.scheduled_departure_at) >= COALESCE(f.actual_arrival_at, f.scheduled_arrival_at)
                                   ELSE COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date) >= COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) END
                               ORDER BY COALESCE(n.actual_departure_at, n.scheduled_departure_at, COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date)::timestamp AT TIME ZONE 'UTC'), n.activity_id
                               LIMIT 1
                         ) nxt ON TRUE
                        WHERE f.user_id = ?
                          AND f.flight_status IN ('COMPLETED','DIVERTED')
                          AND airport.country_geo_entity_id IS NOT NULL
                          AND (stay_override.mode = 'COUNT'
                               OR (stay_override.mode IS NULL
                                   AND (nxt.origin_airport_id IS NULL
                                        OR nxt.origin_airport_id <> airport.geo_entity_id
                                        OR (CASE WHEN nxt.departs_at IS NOT NULL AND COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) IS NOT NULL THEN nxt.departs_at - COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) >= make_interval(mins => ?) ELSE nxt.dep_date <> COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) END))))
"""

@Repository
class JdbcCountryCatalogRepository(private val jdbc: JdbcTemplate) : CountryCatalogRepository {
    override fun findCountingOptions(userId: UUID): CountryCountingOptions? = jdbc.query(
        """SELECT count_western_sahara_city_visits, count_integral_overseas_in_sovereign,
                  transit_threshold_minutes, allow_manual_country_marking
             FROM user_country_counting_options WHERE user_id = ?""".trimIndent(),
        { rs, _ ->
            CountryCountingOptions(
                countWesternSaharaCityVisits = rs.getBoolean(1),
                countIntegralOverseasInSovereign = rs.getBoolean(2),
                transitThresholdMinutes = rs.getInt(3),
                allowManualCountryMarking = rs.getBoolean(4)
            )
        },
        userId
    ).firstOrNull()

    override fun findFlightLandings(userId: UUID, thresholdMinutes: Int): List<FlightLanding> = jdbc.query(
        """SELECT f.activity_id, f.flight_number,
                      COALESCE(airport_iata_on(origin.geo_entity_id, COALESCE(f.scheduled_departure_local::date, f.scheduled_departure_date)), '') AS origin_iata,
                      COALESCE(airport_iata_on(airport.geo_entity_id, COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date)), '') AS destination_iata,
                      country.id AS country_id, country.canonical_name AS country_name, unit.iso_3166_1_alpha2,
                      COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) AS arrived_on,
                      CASE WHEN nxt.origin_airport_id = airport.geo_entity_id
                           THEN (EXTRACT(EPOCH FROM (nxt.departs_at - COALESCE(f.actual_arrival_at, f.scheduled_arrival_at))) / 60)::bigint
                      END AS stay_minutes,
                      stay_override.mode AS override_mode,
                      constituent.constituent_id, constituent_entity.canonical_name AS constituent_name,
                      COALESCE(stay_override.mode = 'COUNT',
                               nxt.origin_airport_id IS NULL OR nxt.origin_airport_id <> airport.geo_entity_id
                               OR (CASE WHEN nxt.departs_at IS NOT NULL AND COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) IS NOT NULL THEN nxt.departs_at - COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) >= make_interval(mins => ?) ELSE nxt.dep_date <> COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) END)) AS counted
                 FROM flight_activity f
                 JOIN activity fa ON fa.id = f.activity_id AND fa.status <> 'SOFT_DELETED' AND fa.deleted_at IS NULL
                 JOIN airport_detail airport
                   ON airport.geo_entity_id = CASE WHEN f.flight_status = 'DIVERTED'
                          THEN COALESCE(f.actual_destination_airport_id, f.destination_airport_id) ELSE f.destination_airport_id END
                 JOIN airport_detail origin ON origin.geo_entity_id = f.origin_airport_id
                 JOIN geo_entity country ON country.id = airport.country_geo_entity_id
                 $AIRPORT_CONSTITUENT_LATERAL
                 LEFT JOIN geo_entity constituent_entity ON constituent_entity.id = constituent.constituent_id
                 LEFT JOIN territorial_unit_detail unit ON unit.geo_entity_id = country.id
                 LEFT JOIN flight_country_stay_override stay_override ON stay_override.activity_id = f.activity_id
                 LEFT JOIN LATERAL (
                      SELECT n.origin_airport_id, COALESCE(n.actual_departure_at, n.scheduled_departure_at) AS departs_at,
                             COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date) AS dep_date
                        FROM flight_activity n
                        JOIN activity na ON na.id = n.activity_id AND na.status <> 'SOFT_DELETED' AND na.deleted_at IS NULL
                       WHERE n.user_id = f.user_id AND n.activity_id <> f.activity_id
                         AND n.flight_status IN ('COMPLETED','DIVERTED','PLANNED')
                         AND CASE WHEN COALESCE(n.actual_departure_at, n.scheduled_departure_at) IS NOT NULL AND COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) IS NOT NULL
                                   THEN COALESCE(n.actual_departure_at, n.scheduled_departure_at) >= COALESCE(f.actual_arrival_at, f.scheduled_arrival_at)
                                   ELSE COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date) >= COALESCE(f.actual_arrival_local::date, f.scheduled_arrival_local::date, f.scheduled_arrival_date) END
                       ORDER BY COALESCE(n.actual_departure_at, n.scheduled_departure_at, COALESCE(n.actual_departure_local::date, n.scheduled_departure_local::date, n.scheduled_departure_date)::timestamp AT TIME ZONE 'UTC'), n.activity_id
                       LIMIT 1
                 ) nxt ON TRUE
                WHERE f.user_id = ? AND f.flight_status IN ('COMPLETED','DIVERTED')
                ORDER BY COALESCE(f.actual_arrival_at, f.scheduled_arrival_at, COALESCE(f.scheduled_arrival_date)::timestamp AT TIME ZONE 'UTC'), f.activity_id""".trimIndent(),
        { rs, _ ->
                FlightLanding(
                    flightId = UUID.fromString(rs.getString("activity_id")),
                    flightNumber = rs.getString("flight_number").orEmpty(),
                    originIata = rs.getString("origin_iata"),
                    destinationIata = rs.getString("destination_iata"),
                    countryId = UUID.fromString(rs.getString("country_id")),
                    countryName = rs.getString("country_name"),
                    countryIsoAlpha2 = rs.getString("iso_3166_1_alpha2"),
                    arrivedOn = rs.getString("arrived_on"),
                    stayMinutes = rs.getLong("stay_minutes").takeUnless { rs.wasNull() },
                    counted = rs.getBoolean("counted"),
                    overrideMode = rs.getString("override_mode"),
                    transitThresholdMinutes = thresholdMinutes,
                    constituentId = rs.getObject("constituent_id", UUID::class.java),
                    constituentName = rs.getString("constituent_name")
                )
            },
        thresholdMinutes, userId
    )

    override fun findCategoryDefinitions(): List<CountryCategoryDefinition> = jdbc.query(
        "SELECT category_code, name_key, description_key, default_included FROM country_category ORDER BY display_order",
        { rs, _ -> CountryCategoryDefinition(rs.getString("category_code"), rs.getString("name_key"), rs.getString("description_key"), rs.getBoolean("default_included")) }
    )

    override fun findCategoryPreferences(userId: UUID): Map<String, Boolean> = jdbc.query(
        "SELECT category_code, included FROM user_country_category_preference WHERE user_id = ?",
        { rs, _ -> rs.getString("category_code") to rs.getBoolean("included") }, userId
    ).toMap()

    override fun countVisitedCountries(userId: UUID, includedCodes: List<String>, options: CountryCountingOptions): Int {
        val placeholders = includedCodes.joinToString(",") { "?" }
        val args = buildList<Any> {
            add(userId)
            add(userId)
            add(userId)
            add(options.transitThresholdMinutes)
            add(options.countIntegralOverseasInSovereign)
            addAll(includedCodes)
            addAll(includedCodes) // second IN list: categories that replace an entry
            add(options.countWesternSaharaCityVisits)
        }
        return jdbc.queryForObject(
            """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT visit.geo_entity_id,
                              visited_entity.entity_type AS origin_entity_type
                         FROM visit_episode visit
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT stop.city_geo_entity_id AS geo_entity_id,
                              'CITY'::varchar AS origin_entity_type
                         FROM road_trip_city_stop stop
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
                          AND trip.capture_mode = 'HISTORICAL_CITIES'
                          AND trip.status = 'COMPLETED'
                          AND NOT stop.is_transit
                       UNION ALL
                       SELECT geo_entity_id, origin_entity_type FROM ($FLIGHT_STAY_SQL) flight_stay
                   ),
                   user_visit_locations AS (
                       SELECT geo_entity_id, origin_entity_type FROM raw_user_visit_locations
                       UNION
                       SELECT relation.parent_geo_entity_id, visited.origin_entity_type
                         FROM user_visit_locations visited
                         JOIN geo_entity_relationship relation
                           ON relation.child_geo_entity_id = visited.geo_entity_id
                          AND relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                          AND (relation.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ? = TRUE)
                   )
                 SELECT COUNT(DISTINCT e.id)::int
                   FROM geo_entity e
                   JOIN territorial_unit_detail unit ON unit.geo_entity_id = e.id
                   JOIN geo_entity_country_category m ON m.geo_entity_id = e.id
                  WHERE e.entity_type = 'TERRITORIAL_UNIT'
                    AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                    AND m.category_code IN ($placeholders)
                    AND NOT EXISTS(
                        SELECT 1 FROM country_category_replacement replaced
                         WHERE replaced.geo_entity_id = e.id AND replaced.category_code IN ($placeholders)
                    )
                    AND EXISTS(
                        SELECT 1 FROM user_visit_locations visit
                         WHERE visit.geo_entity_id = e.id
                           AND (unit.iso_3166_1_alpha2 IS DISTINCT FROM 'EH'
                                OR ? = TRUE OR visit.origin_entity_type <> 'CITY')
                    )""".trimIndent(),
            Int::class.java,
            *args.toTypedArray()
        ) ?: 0
    }

    override fun findCountries(userId: UUID, options: CountryCountingOptions, language: LanguagePreferences): List<CountryItem> = jdbc.query(
        """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT visit.geo_entity_id, visit.ends_on AS visited_on,
                              visited_entity.entity_type AS origin_entity_type
                         FROM visit_episode visit
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT stop.city_geo_entity_id AS geo_entity_id,
                              COALESCE(stop.departure_on, stop.arrival_on, trip.ends_on, trip.starts_on) AS visited_on,
                              'CITY'::varchar AS origin_entity_type
                         FROM road_trip_city_stop stop
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
                          AND trip.capture_mode = 'HISTORICAL_CITIES'
                          AND trip.status = 'COMPLETED'
                          AND NOT stop.is_transit
                       UNION ALL
                       SELECT flight_stay.geo_entity_id, flight_stay.visited_on, flight_stay.origin_entity_type
                         FROM ($FLIGHT_STAY_SQL) flight_stay
                   ),
                   user_visit_locations AS (
                       SELECT geo_entity_id, visited_on, origin_entity_type FROM raw_user_visit_locations
                       UNION
                       SELECT relation.parent_geo_entity_id, visited.visited_on, visited.origin_entity_type
                         FROM user_visit_locations visited
                         JOIN geo_entity_relationship relation
                           ON relation.child_geo_entity_id = visited.geo_entity_id
                          AND relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                          AND (relation.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ? = TRUE)
                   )
                 SELECT e.id, e.canonical_name,
                      unit.iso_3166_1_alpha2, unit.iso_3166_1_alpha3, unit.map_key, unit.flag_asset_key,
                      unit.center_latitude, unit.center_longitude,
                      COALESCE((SELECT n.name FROM geo_entity_name n
                                 WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                 ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                          n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name,
                      COALESCE((SELECT string_agg(m.category_code, ',' ORDER BY m.category_code)
                                  FROM geo_entity_country_category m WHERE m.geo_entity_id = e.id), '') AS category_codes,
                      COALESCE((SELECT string_agg(r.category_code, ',' ORDER BY r.category_code)
                                  FROM country_category_replacement r WHERE r.geo_entity_id = e.id), '') AS replaced_by,
                      EXISTS(
                        SELECT 1 FROM user_visit_locations visit
                         WHERE visit.geo_entity_id = e.id
                           AND (unit.iso_3166_1_alpha2 IS DISTINCT FROM 'EH'
                                OR ? = TRUE OR visit.origin_entity_type <> 'CITY')
                      ) AS visited,
                      (SELECT MAX(visit.visited_on)
                         FROM user_visit_locations visit
                        WHERE visit.geo_entity_id = e.id
                          AND (unit.iso_3166_1_alpha2 IS DISTINCT FROM 'EH'
                               OR ? = TRUE OR visit.origin_entity_type <> 'CITY')) AS last_visited_on
                 FROM geo_entity e
                 JOIN territorial_unit_detail unit ON unit.geo_entity_id = e.id
                WHERE e.entity_type = 'TERRITORIAL_UNIT' AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                ORDER BY 9, e.id""".trimIndent(),
            { rs, _ ->
                val alpha2 = rs.getString("iso_3166_1_alpha2")?.trim()?.takeIf(String::isNotBlank)
                val flagAssetKey = rs.getString("flag_asset_key")?.trim()?.takeIf(String::isNotBlank)
                val flagEmoji = alpha2?.let(::regionalFlagEmoji)
                require(flagEmoji != null || flagAssetKey != null) {
                    "Country catalogue entry ${rs.getString("canonical_name")} has no flag mapping"
                }
                CountryItem(
                    geoEntityId = rs.getObject("id", UUID::class.java),
                    name = rs.getString("display_name"),
                    isoAlpha2 = alpha2,
                    isoAlpha3 = rs.getString("iso_3166_1_alpha3")?.trim()?.takeIf(String::isNotBlank),
                    mapKey = rs.getString("map_key")?.takeIf(String::isNotBlank)
                        ?: rs.getString("iso_3166_1_alpha3")?.trim()?.takeIf(String::isNotBlank)
                        ?: "CUSTOM:${rs.getObject("id", UUID::class.java)}",
                    flagEmoji = flagEmoji,
                    flagAssetKey = flagAssetKey,
                    mapLatitude = rs.getObject("center_latitude", java.lang.Double::class.java)?.toDouble(),
                    mapLongitude = rs.getObject("center_longitude", java.lang.Double::class.java)?.toDouble(),
                    categoryCodes = rs.getString("category_codes").split(',').filter(String::isNotBlank),
                    visited = rs.getBoolean("visited"),
                    lastVisitedOn = rs.getDate("last_visited_on")?.toLocalDate()?.toString(),
                    replacedByCategories = rs.getString("replaced_by").split(',').filter(String::isNotBlank),
                    annualVisitors = TouristArrivals.of(alpha2, rs.getString("map_key")?.takeIf(String::isNotBlank)),
                    population = CountryPopulation.of(alpha2, rs.getString("map_key")?.takeIf(String::isNotBlank)),
                    safetyLevel = TravelSafetyRatings.of(alpha2, rs.getString("map_key")?.takeIf(String::isNotBlank)),
                    dependentOfIso = TerritorySovereigns.of(alpha2)
                )
            },
        userId, userId, userId, options.transitThresholdMinutes, options.countIntegralOverseasInSovereign,
        language.exactTag, language.baseTag, language.exactTag, language.baseTag,
        options.countWesternSaharaCityVisits, options.countWesternSaharaCityVisits
    )

    override fun findFirstTimeWinners(
        userId: UUID, includedCodes: List<String>, options: CountryCountingOptions, language: LanguagePreferences
    ): List<FirstTimeCountryWinner> {
        val placeholders = includedCodes.joinToString(",") { "?" }
        val args = buildList<Any> {
            add(userId); add(userId); add(userId)
            add(options.transitThresholdMinutes)
            add(options.countIntegralOverseasInSovereign)
            add(language.exactTag); add(language.baseTag); add(language.exactTag); add(language.baseTag)
            addAll(includedCodes)
            addAll(includedCodes)
            add(options.countWesternSaharaCityVisits)
        }
        return jdbc.query(
            """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT visit.geo_entity_id, visit.ends_on AS visited_on,
                              visited_entity.entity_type AS origin_entity_type,
                              0 AS source_rank, NULL::uuid AS source_id, NULL::timestamptz AS source_created_at
                         FROM visit_episode visit
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT stop.city_geo_entity_id AS geo_entity_id,
                              COALESCE(stop.departure_on, stop.arrival_on, trip.ends_on, trip.starts_on) AS visited_on,
                              'CITY'::varchar AS origin_entity_type,
                              2 AS source_rank, trip.id AS source_id, trip.created_at AS source_created_at
                         FROM road_trip_city_stop stop
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
                          AND trip.capture_mode = 'HISTORICAL_CITIES'
                          AND trip.status = 'COMPLETED'
                          AND NOT stop.is_transit
                       UNION ALL
                       SELECT flight_stay.geo_entity_id, flight_stay.visited_on, flight_stay.origin_entity_type,
                              1 AS source_rank, flight_stay.flight_id AS source_id, NULL::timestamptz AS source_created_at
                         FROM ($FLIGHT_STAY_SQL) flight_stay
                   ),
                   user_visit_locations AS (
                       SELECT geo_entity_id, visited_on, origin_entity_type, source_rank, source_id, source_created_at
                         FROM raw_user_visit_locations
                       UNION
                       SELECT relation.parent_geo_entity_id, visited.visited_on, visited.origin_entity_type,
                              visited.source_rank, visited.source_id, visited.source_created_at
                         FROM user_visit_locations visited
                         JOIN geo_entity_relationship relation
                           ON relation.child_geo_entity_id = visited.geo_entity_id
                          AND relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                          AND (relation.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ? = TRUE)
                   )
                 SELECT DISTINCT ON (e.id) e.id, unit.iso_3166_1_alpha2,
                        COALESCE((SELECT n.name FROM geo_entity_name n
                                   WHERE n.geo_entity_id = e.id AND lower(n.language_tag) IN (?, ?, 'en')
                                   ORDER BY CASE lower(n.language_tag) WHEN ? THEN 0 WHEN ? THEN 1 ELSE 2 END,
                                            n.is_preferred_name DESC, n.name_type, n.name LIMIT 1), e.canonical_name) AS display_name,
                        CASE WHEN visit.source_rank = 2 THEN visit.source_id END AS trip_id,
                        CASE WHEN visit.source_rank = 1 THEN visit.source_id END AS flight_id
                   FROM geo_entity e
                   JOIN territorial_unit_detail unit ON unit.geo_entity_id = e.id
                   JOIN user_visit_locations visit ON visit.geo_entity_id = e.id
                  WHERE e.entity_type = 'TERRITORIAL_UNIT'
                    AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')
                    AND EXISTS(SELECT 1 FROM geo_entity_country_category m
                                WHERE m.geo_entity_id = e.id AND m.category_code IN ($placeholders))
                    AND NOT EXISTS(
                        SELECT 1 FROM country_category_replacement replaced
                         WHERE replaced.geo_entity_id = e.id AND replaced.category_code IN ($placeholders)
                    )
                    AND (unit.iso_3166_1_alpha2 IS DISTINCT FROM 'EH' OR ? = TRUE OR visit.origin_entity_type <> 'CITY')
                  ORDER BY e.id, (visit.source_rank = 0 AND visit.visited_on IS NULL) DESC, visit.visited_on ASC NULLS LAST, visit.source_rank ASC,
                           visit.source_created_at ASC NULLS LAST, visit.source_id ASC NULLS LAST""".trimIndent(),
            { rs, _ ->
                FirstTimeCountryWinner(
                    FirstTimeCountry(rs.getString("iso_3166_1_alpha2")?.trim()?.uppercase()?.takeIf(String::isNotBlank), rs.getString("display_name")),
                    rs.getObject("trip_id", UUID::class.java),
                    rs.getObject("flight_id", UUID::class.java)
                )
            },
            *args.toTypedArray()
        )
    }

    override fun findCategoryCodes(): Set<String> =
        jdbc.query("SELECT category_code FROM country_category") { rs, _ -> rs.getString(1) }.toSet()

    override fun upsertCountingOptions(userId: UUID, options: CountryCountingOptions) {
        jdbc.update(
            """INSERT INTO user_country_counting_options(
                   user_id, count_western_sahara_city_visits, count_integral_overseas_in_sovereign,
                   transit_threshold_minutes, allow_manual_country_marking, updated_at
               )
               VALUES (?, ?, ?, ?, ?, now())
               ON CONFLICT (user_id) DO UPDATE SET
                 count_western_sahara_city_visits = EXCLUDED.count_western_sahara_city_visits,
                 count_integral_overseas_in_sovereign = EXCLUDED.count_integral_overseas_in_sovereign,
                 transit_threshold_minutes = EXCLUDED.transit_threshold_minutes,
                 allow_manual_country_marking = EXCLUDED.allow_manual_country_marking,
                 updated_at = now()""".trimIndent(),
            userId, options.countWesternSaharaCityVisits, options.countIntegralOverseasInSovereign,
            options.transitThresholdMinutes, options.allowManualCountryMarking
        )
    }

    override fun upsertCategoryPreferences(userId: UUID, includedByCode: Map<String, Boolean>) {
        jdbc.batchUpdate(
            """INSERT INTO user_country_category_preference(user_id, category_code, included, updated_at)
               VALUES (?, ?, ?, now())
               ON CONFLICT (user_id, category_code) DO UPDATE SET included = EXCLUDED.included, updated_at = now()""".trimIndent(),
            includedByCode.map { (code, included) -> arrayOf<Any?>(userId, code, included) }
        )
    }

    private fun regionalFlagEmoji(alpha2: String): String? {
        val code = alpha2.uppercase().takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } } ?: return null
        return code.map { char -> String(Character.toChars(0x1F1E6 + (char.code - 'A'.code))) }.joinToString("")
    }
}
