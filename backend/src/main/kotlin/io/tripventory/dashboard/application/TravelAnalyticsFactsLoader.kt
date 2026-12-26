package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.AnalyticsFactDate
import io.tripventory.footprint.application.stopFactDate
import io.tripventory.footprint.application.visitFactDate
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.sets.application.WorldSetCatalogLoader
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.analytics.AnalyticsDatePrecision
import io.tripventory.shared.domain.analytics.AnalyticsEvidence
import io.tripventory.shared.domain.analytics.AnalyticsFacts
import io.tripventory.shared.domain.analytics.AnalyticsFlight
import io.tripventory.shared.domain.analytics.AnalyticsKind
import io.tripventory.shared.domain.analytics.AnalyticsSource
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.EvidenceSourceKind
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID

/** One owner-scoped snapshot; the source readers remain the authorities for eligibility and credit. */
@Service
class TravelAnalyticsFactsLoader(
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService,
    private val jdbc: JdbcTemplate,
    private val worldSets: WorldSetCatalogLoader,
    private val countryEvidence: CountryEvidenceReader,
) {
    private val continents by lazy { ContinentCatalogLoader.loadResource() }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun load(userId: UUID): AnalyticsFacts = loadSnapshot(userId).facts

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun loadSnapshot(userId: UUID): AnalyticsSnapshot {
        val (options, flightRead) = countries.overviewFlights(userId)
        val projection = footprint.analyticsProjection(userId)
        val routeDistances = mutableMapOf<Pair<UUID?, UUID?>, Double?>()
        val flightFacts = flightRead.flights.map { row ->
            val key = row.originAirportId to row.destinationAirportId
            if (!routeDistances.containsKey(key)) routeDistances[key] = flightDistance(row)
            analyticsFlight(row, routeDistances[key])
        }
        val raw = analyticsEvidence(flightRead, flightFacts, projection) + countryEvidence.read(userId, options, flightRead.landings, projection)
        val countryIds = raw.filter { it.kind == AnalyticsKind.COUNTRY }.map { UUID.fromString(it.entityId) }.toSet()
        // Reuse the Countries reader's exact categories and replacements, but not its date aggregate.
        val visibleCountries = countries.overviewCountries(
            userId, null, options, flightRead.landings, countryIds,
            includeStoredVisits = false, readLifetimeLastVisit = false,
        ).countries
        val countryKeys = visibleCountries.mapTo(hashSetOf()) { it.geoEntityId.toString() }
        val visibleCities = visibleCities(projection.result.cities.keys)
        val memberships = attractionMemberships(projection.result.places.keys)
        val evidence = raw.flatMap { item ->
            when (item.kind) {
                AnalyticsKind.COUNTRY -> listOfNotNull(item.takeIf { it.entityId in countryKeys })
                AnalyticsKind.CITY -> listOfNotNull(item.takeIf { it.entityId in visibleCities })
                AnalyticsKind.SIGHT -> memberships[item.entityId].orEmpty().map { kind ->
                    item.copy(kind = kind, source = item.source.copy(kind = kind))
                }
                else -> listOf(item)
            }
        }
        val continentsOf = visibleCountries.associate { country ->
            country.geoEntityId.toString() to setOfNotNull(country.isoAlpha3?.let { continents.assignmentOf(it)?.productContinent?.name })
        }
        val revision = jdbc.queryForObject(
            """SELECT COALESCE((SELECT EXTRACT(EPOCH FROM MAX(updated_at))::text FROM user_country_category_preference WHERE user_id = ?), '')
                    || '|' || COALESCE((SELECT EXTRACT(EPOCH FROM updated_at)::text FROM user_country_counting_options WHERE user_id = ?), '')""",
            String::class.java, userId, userId,
        ).orEmpty()
        val preferencesVersion = java.security.MessageDigest.getInstance("SHA-256")
            .digest("$userId|$revision".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
        return AnalyticsSnapshot(AnalyticsFacts(evidence, flightFacts, continentsOf), preferencesVersion)
    }

    /** Use the same country/GeoNames identity predicate as PlaceSnapshotService, for touched cities only. */
    private fun visibleCities(ids: Set<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val catalog = worldSets.catalog
        return jdbc.query(
            """SELECT e.id, e.canonical_name,
                      (SELECT n.name FROM geo_entity_name n WHERE n.geo_entity_id = e.id AND lower(n.language_tag) = 'en'
                        ORDER BY n.is_preferred_name DESC, n.name_type, n.name LIMIT 1) AS display_name,
                      ARRAY(SELECT unit.iso_3166_1_alpha3 FROM geo_entity_relationship r
                             JOIN territorial_unit_detail unit ON unit.geo_entity_id = r.parent_geo_entity_id
                            WHERE r.child_geo_entity_id = e.id AND unit.iso_3166_1_alpha3 IS NOT NULL
                              AND r.relationship_type IN ('CONTAINS','PART_OF','LOCATED_IN')
                              AND unit.unit_kind IN ('SOVEREIGN_STATE','DEPENDENT_TERRITORY','DE_FACTO_ENTITY')) AS countries,
                      ARRAY(SELECT x.external_id FROM geo_entity_external_id x
                            WHERE x.geo_entity_id = e.id AND x.source_code = 'GEONAMES') AS identities
                 FROM geo_entity e WHERE e.id = ANY(?::uuid[]) AND e.entity_type = 'CITY'""".trimIndent(),
            { rs, _ ->
                val countries = (rs.getArray("countries").array as Array<*>).mapNotNull { it?.toString()?.trim() }
                val identities = (rs.getArray("identities").array as Array<*>).mapNotNull { it?.toString()?.toLongOrNull() }.toSet()
                rs.getString("id").takeIf {
                    catalog.isNationalCapital(countries, identities) ||
                        catalog.isTopCity(countries, identities, setOfNotNull(rs.getString("canonical_name"), rs.getString("display_name")))
                }
            }, ids.map(UUID::fromString).toTypedArray(),
        ).filterNotNull().toSet()
    }

    /** Exact active system-set membership, not rank or presumed UNESCO scope. */
    private fun attractionMemberships(ids: Set<String>): Map<String, Set<AnalyticsKind>> {
        if (ids.isEmpty()) return emptyMap()
        return jdbc.query(
            """SELECT DISTINCT cm.geo_entity_id, c.system_code
                 FROM collection_member cm JOIN collection c ON c.id = cm.collection_id
                WHERE cm.removed_at IS NULL AND c.collection_kind = 'SYSTEM_SET'
                  AND c.system_code IN ('WORLD_UNESCO','TOP_1000_SIGHTS')
                  AND cm.geo_entity_id = ANY(?::uuid[])""".trimIndent(),
            { rs, _ -> rs.getString("geo_entity_id") to if (rs.getString("system_code") == "WORLD_UNESCO") AnalyticsKind.UNESCO else AnalyticsKind.SIGHT },
            ids.map(UUID::fromString).toTypedArray(),
        ).groupBy({ it.first }, { it.second }).mapValues { it.value.toSet() }
    }
}

private fun flightDistance(row: OverviewFlightRead): Double? = FlightDistanceCalculator.tryGreatCircleKm(
    row.origin?.latitude, row.origin?.longitude, row.destination?.latitude, row.destination?.longitude,
)

internal fun analyticsFlight(row: OverviewFlightRead, distance: Double? = flightDistance(row)): AnalyticsFlight {
    val precision = AnalyticsDatePrecision.valueOf(row.timePrecision)
    val span = when (precision) {
        AnalyticsDatePrecision.MONTH, AnalyticsDatePrecision.YEAR -> {
            // Schema requires both recorded bounds for coarse historical flights.
            val start = checkNotNull(row.departureSpanStart).toKotlinLocalDate()
            val end = checkNotNull(row.departureSpanEnd).toKotlinLocalDate()
            check(start <= end)
            WrappedSpan(start, end)
        }
        AnalyticsDatePrecision.EXACT_INSTANT, AnalyticsDatePrecision.DATE_ONLY -> WrappedSpan.day(row.departureDate.toKotlinLocalDate())
        else -> error("Unsupported flight precision")
    }
    val minutes = if (precision == AnalyticsDatePrecision.EXACT_INSTANT && row.departure != null && row.arrival != null) {
        Duration.between(row.departure, row.arrival).toMinutes().takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    } else null
    return AnalyticsFlight(
        checkNotNull(row.flightId).toString(), span, precision,
        checkNotNull(row.originAirportId).toString(), checkNotNull(row.destinationAirportId).toString(),
        distance, minutes, row.flightNumber, row.origin?.iata, row.destination?.iata, row.diverted,
    )
}

data class AnalyticsSnapshot(val facts: AnalyticsFacts, val preferencesVersion: String)

/** Materialize source dates by the typed fact ID, never by Because.occurredOn or a derived latest date. */
internal fun analyticsEvidence(
    flightRead: CountryFlightOverview,
    flights: List<AnalyticsFlight>,
    projection: FootprintProjection,
): List<AnalyticsEvidence> = buildList<AnalyticsEvidence> {
    val sourceDates = buildMap<Pair<EvidenceSourceKind, String>, AnalyticsFactDate> {
        projection.facts.visits.forEach { put(EvidenceSourceKind.DIRECT_VISIT to it.id, visitFactDate(it)) }
        projection.facts.stops.forEach { put(EvidenceSourceKind.TRIP_STOP to it.id, stopFactDate(it)) }
        projection.facts.achievements.forEach {
            put(EvidenceSourceKind.ATTRACTION_ACHIEVEMENT to it.id, AnalyticsFactDate(it.occurredOn?.let { day -> WrappedSpan.day(day) }, it.occurredOn != null))
        }
    }
    fun fact(entity: String, kind: AnalyticsKind, because: Because): AnalyticsEvidence? {
        if (because.sourceKind == EvidenceSourceKind.FLIGHT) return null // canonical landing reader below
        val date = sourceDates[because.sourceKind to because.sourceId] ?: return null
        return AnalyticsEvidence(entity, kind, date.span, date.span != null && date.exactDays,
            AnalyticsSource(kind, because.sourceId, because.sourceKind))
    }
    projection.result.cities.forEach { (id, reasons) -> reasons.mapNotNullTo(this) { fact(id, AnalyticsKind.CITY, it) } }
    projection.result.places.forEach { (id, reasons) -> reasons.mapNotNullTo(this) { fact(id, AnalyticsKind.SIGHT, it) } }
    addAll(airportAnalyticsEvidence(flightRead, flights))
}.let { rows ->
    // Propagation can reach the same entity by multiple paths. Each source counts once,
    // except the two explicit endpoints of the same flight (including a circular flight).
    val (airports, other) = rows.partition { it.kind == AnalyticsKind.AIRPORT }
    airports + other.distinctBy { Triple(it.entityId, it.kind, it.source) }
}

/** Endpoint dates are independent of departure-year flight selection, including New Year arrivals. */
internal fun airportAnalyticsEvidence(flightRead: CountryFlightOverview, flights: List<AnalyticsFlight>): List<AnalyticsEvidence> = buildList<AnalyticsEvidence> {
    val rows = flightRead.flights.associateBy { checkNotNull(it.flightId).toString() }
    flights.forEach { flight ->
        val row = rows.getValue(flight.segmentId)
        val exact = flight.datePrecision == AnalyticsDatePrecision.EXACT_INSTANT || flight.datePrecision == AnalyticsDatePrecision.DATE_ONLY
        val arrival = when (flight.datePrecision) {
            AnalyticsDatePrecision.EXACT_INSTANT -> row.arrivalDate?.toKotlinLocalDate()?.let { WrappedSpan.day(it) }
            else -> flight.departureSpan
        }
        add(AnalyticsEvidence(flight.originAirportId, AnalyticsKind.AIRPORT, flight.departureSpan, exact,
            AnalyticsSource(AnalyticsKind.AIRPORT, flight.segmentId, EvidenceSourceKind.FLIGHT)))
        // Same airport is still two movements, not one deduplicated entity/source pair.
        add(AnalyticsEvidence(flight.destinationAirportId, AnalyticsKind.AIRPORT, arrival, exact && arrival != null,
            AnalyticsSource(AnalyticsKind.AIRPORT, flight.segmentId, EvidenceSourceKind.FLIGHT)))

    }
}
