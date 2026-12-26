package io.tripventory.countries.infrastructure.jdbc

import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.common.regionalFlagEmoji
import io.tripventory.countries.application.AirportContactRead
import io.tripventory.countries.application.ConstituentAirportLinker
import io.tripventory.countries.application.CountryCatalogRepository
import io.tripventory.countries.application.CountryMemberFact
import io.tripventory.countries.application.CountryCategoryDefinition
import io.tripventory.countries.application.CountryCountingOptions
import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.CountryItem
import io.tripventory.countries.application.CountryPopulation
import io.tripventory.countries.application.FirstTimeCountryWinner
import io.tripventory.countries.application.FirstTimeCountry
import io.tripventory.countries.application.FlightLanding
import io.tripventory.countries.application.OverviewCountryCatalog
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
internal const val AIRPORT_CONSTITUENT_LATERAL = """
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

private const val COUNTRY_CATALOGUE_FILTER =
    "e.entity_type = 'TERRITORIAL_UNIT' AND e.lifecycle_status IN ('ACTIVE','HISTORICAL','CLOSED')"

// Count at the constituent first; the country hierarchy can then also credit its parent.
private const val FLIGHT_STAY_SQL = """
    SELECT geo_entity_id, CASE WHEN length(visited_on) = 10 THEN visited_on::date END AS visited_on, 'AIRPORT'::varchar AS origin_entity_type, flight_id
      FROM unnest(?::uuid[], ?::text[], ?::uuid[]) AS landing(geo_entity_id, visited_on, flight_id)
"""

// The lateral boundary keeps the recursive step on the child index even with a large global catalogue.
internal const val VISITED_PARENT_LOOKUP = """
    JOIN LATERAL (
         SELECT relation.parent_geo_entity_id
           FROM geo_entity_relationship relation
          WHERE relation.child_geo_entity_id = visited.geo_entity_id
            AND relation.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
            AND (relation.source_code <> 'TRIPVENTORY_INTEGRAL_OVERSEAS' OR ? = TRUE)
          OFFSET 0
    ) relation ON TRUE
"""

@Repository
class JdbcCountryCatalogRepository(
    private val jdbc: JdbcTemplate,
    private val footprint: UserFootprintService,
) : CountryCatalogRepository {
    // Start the catalogue walk at the first territorial unit of each policy-approved path.
    // The catalogue still decides which ancestors count under the current overseas setting.
    private fun countryRoots(userId: UUID, options: CountryCountingOptions): List<Any> {
        val result = footprint.analyticsProjection(userId, options.allowManualCountryMarking).result
        val roots = result.territorialUnits.flatMap { (unit, paths) ->
            paths.filter { path -> path.path.first { it in result.territorialUnits } == unit }
                .map { Triple(it.sourceKind, UUID.fromString(it.sourceId), UUID.fromString(unit)) }
        }.distinct()
        val visits = roots.filter { it.first == EvidenceSourceKind.DIRECT_VISIT }
        val stops = roots.filter { it.first == EvidenceSourceKind.TRIP_STOP }
        return listOf(
            visits.map { it.second }.toTypedArray(), visits.map { it.third }.toTypedArray(), userId,
            stops.map { it.second }.toTypedArray(), stops.map { it.third }.toTypedArray(), userId,
        )
    }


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

    private val flightLandings = JdbcCountryFlightLandings(jdbc)

    override fun findFlightLandings(userId: UUID, thresholdMinutes: Int, includeIata: Boolean): List<FlightLanding> =
        flightLandings.find(userId, thresholdMinutes, includeIata).landings

    override fun findFlightLanding(userId: UUID, flightId: UUID, thresholdMinutes: Int): FlightLanding? =
        flightLandings.find(userId, thresholdMinutes, includeIata = true, selectedFlightId = flightId).landings.singleOrNull()

    override fun findFlightOverview(userId: UUID, thresholdMinutes: Int): CountryFlightOverview =
        flightLandings.find(userId, thresholdMinutes, includeIata = true, includeOverview = true)

    override fun findAirportContacts(userId: UUID, thresholdMinutes: Int): List<AirportContactRead> =
        flightLandings.find(userId, thresholdMinutes, includeIata = false, includeContacts = true).contacts

    private fun flightStayArgs(landings: List<FlightLanding>, keepFlightIds: Boolean = false): List<Any> {
        val counted = landings.filter { it.counted }
        // Progress and counts need one visit per landing unit with its latest local date.
        val projected = if (keepFlightIds) counted else counted.groupingBy { it.constituentId ?: it.countryId }
            .reduce { _, latest, candidate -> if (candidate.arrivedOn > latest.arrivedOn) candidate else latest }.values
        return listOf(
            projected.map { it.constituentId ?: it.countryId }.toTypedArray(),
            projected.map { it.arrivedOn }.toTypedArray(),
            projected.map { it.flightId }.toTypedArray(),
        )
    }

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
            addAll(countryRoots(userId, options))
            addAll(flightStayArgs(findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false)))
            add(options.countIntegralOverseasInSovereign)
            addAll(includedCodes)
            addAll(includedCodes) // second IN list: categories that replace an entry
            add(options.countWesternSaharaCityVisits)
        }
        return jdbc.queryForObject(
            """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT root.unit_id AS geo_entity_id,
                              visited_entity.entity_type AS origin_entity_type
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN visit_episode visit ON visit.id = root.source_id
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT root.unit_id AS geo_entity_id,
                              place.entity_type::varchar AS origin_entity_type
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN road_trip_city_stop stop ON stop.id = root.source_id
                         JOIN geo_entity place ON place.id = stop.city_geo_entity_id AND place.entity_type IN ('CITY', 'ATTRACTION')
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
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
                         $VISITED_PARENT_LOOKUP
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

    override fun findCountries(
        userId: UUID, options: CountryCountingOptions, language: LanguagePreferences, landings: List<FlightLanding>
    ): List<CountryItem> = readCountries(userId, options, language, landings)

    override fun findOverviewCountries(
        userId: UUID, options: CountryCountingOptions, language: LanguagePreferences, landings: List<FlightLanding>,
        candidateIds: Set<UUID>, includeStoredVisits: Boolean, readLifetimeLastVisit: Boolean
    ): OverviewCountryCatalog {
        require(!includeStoredVisits || readLifetimeLastVisit)
        val includedIds = jdbc.query(
            """WITH enabled_categories AS (
                   SELECT c.category_code
                     FROM country_category c
                     LEFT JOIN user_country_category_preference p ON p.category_code = c.category_code AND p.user_id = ?
                    WHERE COALESCE(p.included, c.default_included)
               )
               SELECT e.id
                 FROM territorial_unit_detail unit
                 JOIN geo_entity e ON e.id = unit.geo_entity_id
                WHERE $COUNTRY_CATALOGUE_FILTER
                  AND EXISTS (
                      SELECT 1 FROM geo_entity_country_category m JOIN enabled_categories c USING (category_code)
                       WHERE m.geo_entity_id = e.id
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM country_category_replacement r JOIN enabled_categories c USING (category_code)
                       WHERE r.geo_entity_id = e.id
                  )""".trimIndent(),
            { rs, _ -> rs.getObject(1, UUID::class.java) }, userId
        )
        if (includedIds.isEmpty()) return OverviewCountryCatalog(0, emptyList())
        val visibleCandidates = includedIds.filter { it in candidateIds }
        if (!includeStoredVisits && visibleCandidates.isEmpty()) return OverviewCountryCatalog(includedIds.size, emptyList())
        // PostgreSQL estimates this recursive read high enough to compile it on every request.
        // On stock PostgreSQL the compilation dominates its small per-user lookup.
        if (readLifetimeLastVisit) jdbc.execute("SET LOCAL jit = off")
        val countries = readCountries(
            userId, options, language, landings, OverviewSelection(includedIds, visibleCandidates, includeStoredVisits),
            readLifetimeLastVisit = readLifetimeLastVisit,
        )
        return OverviewCountryCatalog(includedIds.size, countries)
    }

    private data class OverviewSelection(val included: List<UUID>, val candidates: List<UUID>, val includeStoredVisits: Boolean)

    private fun readCountries(
        userId: UUID, options: CountryCountingOptions, language: LanguagePreferences, landings: List<FlightLanding>,
        selection: OverviewSelection? = null,
        readLifetimeLastVisit: Boolean = true,
    ): List<CountryItem> {
        require(readLifetimeLastVisit || (selection != null && !selection.includeStoredVisits))
        val selectionSql = when {
            selection == null -> ""
            !readLifetimeLastVisit -> "AND e.id = ANY(?::uuid[])"
            else -> "AND e.id = ANY(?::uuid[]) AND ((? = TRUE AND latest.geo_entity_id IS NOT NULL) OR e.id = ANY(?::uuid[]))"
        }
        val args = buildList<Any> {
            if (readLifetimeLastVisit) {
                addAll(countryRoots(userId, options))
                addAll(flightStayArgs(landings))
                add(options.countIntegralOverseasInSovereign)
                add(options.countWesternSaharaCityVisits)
            }
            add(language.exactTag)
            add(language.baseTag)
            add(language.exactTag)
            add(language.baseTag)
            selection?.let {
                if (readLifetimeLastVisit) {
                    add(it.included.toTypedArray())
                    add(it.includeStoredVisits)
                }
                add(it.candidates.toTypedArray())
            }
        }
        val visitCtes = if (readLifetimeLastVisit) """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT root.unit_id AS geo_entity_id, visit.ends_on AS visited_on,
                              visited_entity.entity_type AS origin_entity_type
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN visit_episode visit ON visit.id = root.source_id
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT root.unit_id AS geo_entity_id,
                              COALESCE(stop.departure_on, stop.arrival_on, trip.ends_on, trip.starts_on) AS visited_on,
                              place.entity_type::varchar AS origin_entity_type
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN road_trip_city_stop stop ON stop.id = root.source_id
                         JOIN geo_entity place ON place.id = stop.city_geo_entity_id AND place.entity_type IN ('CITY', 'ATTRACTION')
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
                          AND trip.status = 'COMPLETED'
                          AND NOT stop.is_transit
                       UNION ALL
                       SELECT flight_stay.geo_entity_id, flight_stay.visited_on, flight_stay.origin_entity_type
                         FROM ($FLIGHT_STAY_SQL) flight_stay
                   ),
                   user_visit_locations AS (
                       SELECT geo_entity_id, MAX(visited_on) AS visited_on, origin_entity_type
                         FROM raw_user_visit_locations
                        GROUP BY geo_entity_id, origin_entity_type
                       UNION
                       SELECT relation.parent_geo_entity_id, visited.visited_on, visited.origin_entity_type
                         FROM user_visit_locations visited
                         $VISITED_PARENT_LOOKUP
                   ),
                   latest_visits AS (
                       SELECT visit.geo_entity_id, MAX(visit.visited_on) AS last_visited_on
                         FROM user_visit_locations visit
                         JOIN territorial_unit_detail unit ON unit.geo_entity_id = visit.geo_entity_id
                        WHERE unit.iso_3166_1_alpha2 IS DISTINCT FROM 'EH'
                           OR ? = TRUE OR visit.origin_entity_type <> 'CITY'
                        GROUP BY visit.geo_entity_id
                   )""" else ""
        val visitFields = if (readLifetimeLastVisit) "latest.geo_entity_id IS NOT NULL AS visited, latest.last_visited_on"
            else "TRUE AS visited, NULL::date AS last_visited_on"
        val visitJoin = if (readLifetimeLastVisit) "LEFT JOIN latest_visits latest ON latest.geo_entity_id = e.id" else ""
        return jdbc.query(
        """$visitCtes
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
                      $visitFields
                 FROM geo_entity e
                 JOIN territorial_unit_detail unit ON unit.geo_entity_id = e.id
                 $visitJoin
                WHERE $COUNTRY_CATALOGUE_FILTER
                      $selectionSql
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
                    mapLatitude = rs.getObject("center_latitude", Double::class.javaObjectType),
                    mapLongitude = rs.getObject("center_longitude", Double::class.javaObjectType),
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
            *args.toTypedArray()
        )
    }

    override fun findCountryMembers(ids: Set<UUID>): List<CountryMemberFact> = jdbc.query(
        """SELECT e.id, unit.iso_3166_1_alpha2, unit.iso_3166_1_alpha3, unit.map_key,
                  COALESCE((SELECT string_agg(m.category_code, ',' ORDER BY m.category_code)
                              FROM geo_entity_country_category m WHERE m.geo_entity_id = e.id), '') AS category_codes
             FROM geo_entity e
             JOIN territorial_unit_detail unit ON unit.geo_entity_id = e.id
            WHERE $COUNTRY_CATALOGUE_FILTER AND e.id = ANY(?::uuid[])
            ORDER BY e.id""".trimIndent(),
        { rs, _ ->
            val alpha2 = rs.getString("iso_3166_1_alpha2")?.trim()?.takeIf(String::isNotBlank)
            CountryMemberFact(
                geoEntityId = rs.getObject("id", UUID::class.java),
                categoryCodes = rs.getString("category_codes").split(',').filter(String::isNotBlank),
                annualVisitors = TouristArrivals.of(alpha2, rs.getString("map_key")?.takeIf(String::isNotBlank)),
                isoAlpha3 = rs.getString("iso_3166_1_alpha3")?.trim(),
            )
        },
        ids.toTypedArray()
    )

    override fun findFirstTimeWinners(
        userId: UUID, includedCodes: List<String>, options: CountryCountingOptions, language: LanguagePreferences
    ): List<FirstTimeCountryWinner> {
        val placeholders = includedCodes.joinToString(",") { "?" }
        val args = buildList<Any> {
            addAll(countryRoots(userId, options))
            addAll(flightStayArgs(findFlightLandings(userId, options.transitThresholdMinutes, includeIata = false), keepFlightIds = true))
            add(options.countIntegralOverseasInSovereign)
            add(language.exactTag); add(language.baseTag); add(language.exactTag); add(language.baseTag)
            addAll(includedCodes)
            addAll(includedCodes)
            add(options.countWesternSaharaCityVisits)
        }
        return jdbc.query(
            """WITH RECURSIVE raw_user_visit_locations AS (
                       SELECT root.unit_id AS geo_entity_id, visit.ends_on AS visited_on,
                              visited_entity.entity_type AS origin_entity_type,
                              0 AS source_rank, NULL::uuid AS source_id, NULL::timestamptz AS source_created_at
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN visit_episode visit ON visit.id = root.source_id
                         JOIN activity visit_activity
                           ON visit_activity.id = visit.activity_id AND visit_activity.user_id = visit.user_id
                          AND visit_activity.deleted_at IS NULL AND visit_activity.status <> 'SOFT_DELETED'
                         JOIN geo_entity visited_entity ON visited_entity.id = visit.geo_entity_id
                        WHERE visit.user_id = ?
                          AND visited_entity.entity_type IN ('TERRITORIAL_UNIT','CITY','ATTRACTION')
                       UNION ALL
                       SELECT root.unit_id AS geo_entity_id,
                              COALESCE(stop.departure_on, stop.arrival_on, trip.ends_on, trip.starts_on) AS visited_on,
                              place.entity_type::varchar AS origin_entity_type,
                              2 AS source_rank, trip.id AS source_id, trip.created_at AS source_created_at
                         FROM unnest(?::uuid[], ?::uuid[]) AS root(source_id, unit_id)
                         JOIN road_trip_city_stop stop ON stop.id = root.source_id
                         JOIN geo_entity place ON place.id = stop.city_geo_entity_id AND place.entity_type IN ('CITY', 'ATTRACTION')
                         JOIN road_trip_entry trip
                           ON trip.id = stop.road_trip_id AND trip.user_id = stop.user_id
                         JOIN activity trip_activity
                           ON trip_activity.id = trip.activity_id AND trip_activity.user_id = trip.user_id
                          AND trip_activity.deleted_at IS NULL AND trip_activity.status <> 'SOFT_DELETED'
                        WHERE stop.user_id = ?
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
                         $VISITED_PARENT_LOOKUP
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

    override fun findAirportCountryCandidates(airportId: UUID): Pair<UUID?, UUID?> = jdbc.query(
        """SELECT constituent.constituent_id, airport.country_geo_entity_id
             FROM airport_detail airport
             $AIRPORT_CONSTITUENT_LATERAL
            WHERE airport.geo_entity_id = ?""".trimIndent(),
        { rs, _ ->
            rs.getObject("constituent_id", UUID::class.java) to rs.getObject("country_geo_entity_id", UUID::class.java)
        },
        airportId,
    ).firstOrNull() ?: (null to null)

}
