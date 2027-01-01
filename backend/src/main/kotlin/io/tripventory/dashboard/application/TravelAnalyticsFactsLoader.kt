package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.countries.application.CountryEvidenceReader
import io.tripventory.countries.application.CountryFlightOverview
import io.tripventory.countries.application.OverviewFlightRead
import io.tripventory.footprint.application.FootprintProjection
import io.tripventory.footprint.application.CountrySourceProjection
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
import io.tripventory.shared.domain.analytics.AnalyticsPeriod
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
import java.util.function.BiConsumer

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
    fun load(userId: UUID): AnalyticsFacts = facts(userId)

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun loadWithPhases(userId: UUID, observer: BiConsumer<String, Long>): AnalyticsFacts = facts(userId, observer = observer)

    private fun facts(userId: UUID, countriesOnly: Boolean = false, observer: BiConsumer<String, Long>? = null): AnalyticsFacts {
        val (options, flightRead) = analyticsPhase(observer, "flight-read") { countries.analyticsFlights(userId) }
        // Geography depends on entity and explicit sides, not on the number of repeated visits.
        // Expand each original typed source below, using its own authoritative dates.
        val projection = analyticsPhase(observer, "non-flight-sources") { footprint.countryAnalyticsProjection(userId) }
        val countryEvents = analyticsPhase(observer, "country-evidence") { countryEvidence.readSources(options, flightRead.landings, projection) }
        val visibleCountries = analyticsPhase(observer, "country-metadata") {
            val countryIds = countryEvents.mapTo(hashSetOf()) { it.entityId }.mapTo(hashSetOf(), UUID::fromString)
            // Same included-country SQL as Overview, without loading localized names, flags or other unused metadata.
            countries.analyticsCountryMetadata(userId, options, flightRead.landings, countryIds)
        }
        val countryKeys = visibleCountries.mapTo(hashSetOf()) { it.geoEntityId.toString() }
        if (countriesOnly) {
            return AnalyticsFacts(evidence = countryEvents.filter { it.entityId in countryKeys })
        }
        val flightFacts = analyticsPhase(observer, "flight-facts") {
            val routeDistances = mutableMapOf<Pair<UUID?, UUID?>, Double?>()
            // A passenger usually revisits the same airport IDs many times. Keep one canonical
            // string per endpoint for this owner-scoped snapshot, never a cross-request cache.
            val airportKeys = HashMap<UUID, String>()
            flightRead.flights.map { row ->
                val key = row.originAirportId to row.destinationAirportId
                if (!routeDistances.containsKey(key)) routeDistances[key] = flightDistance(row)
                analyticsFlight(row, routeDistances[key], airportKeys)
            }
        }
        val visibleCities = analyticsPhase(observer, "city-membership") { visibleCities(projection.result.cities.keys) }
        val memberships = analyticsPhase(observer, "attraction-membership") { attractionMemberships(projection.result.places.keys) }
        return analyticsPhase(observer, "assembly") {
            val evidence = buildList {
                addAll(airportAnalyticsEvidence(flightRead, flightFacts))
                countryEvents.filterTo(this) { it.entityId in countryKeys }
                if (visibleCities.isNotEmpty() || memberships.isNotEmpty()) {
                    placeEvidence(projection).forEach { item ->
                        if (item.kind == AnalyticsKind.CITY) {
                            if (item.entityId in visibleCities) add(item)
                        } else {
                            memberships[item.entityId].orEmpty().forEach { kind ->
                                add(item.copy(kind = kind, source = item.source.copy(kind = kind)))
                            }
                        }
                    }
                }
            }
            val continentsOf = visibleCountries.associate { country ->
                country.geoEntityId.toString() to setOfNotNull(country.isoAlpha3?.let { continents.assignmentOf(it)?.productContinent?.name })
            }
            AnalyticsFacts(evidence, flightFacts, continentsOf)
        }
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun loadSnapshot(userId: UUID, countriesOnly: Boolean = false): AnalyticsSnapshot =
        AnalyticsSnapshot(facts(userId, countriesOnly), countingVersion(userId))

    /** Opaque version of the traveller's counting choices; it does not change when only their history does. */
    fun countingVersion(userId: UUID): String {
        val revision = jdbc.queryForObject(
            """SELECT COALESCE((SELECT string_agg(c.category_code || '=' || COALESCE(p.included,c.default_included)::text,
                            ',' ORDER BY c.category_code)
                          FROM country_category c LEFT JOIN user_country_category_preference p
                            ON p.category_code=c.category_code AND p.user_id=?), '')
                    || '|' || COALESCE((SELECT concat_ws(',',count_western_sahara_city_visits,
                           count_integral_overseas_in_sovereign,transit_threshold_minutes,allow_manual_country_marking)
                         FROM user_country_counting_options WHERE user_id = ?), '')""",
            String::class.java, userId, userId,
        ).orEmpty()
        return java.security.MessageDigest.getInstance("SHA-256")
            .digest("$userId|$revision".toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }

    /** Match entity cards using country, GeoNames and canonical name. Localize only returned rows. */
    private fun visibleCities(ids: Set<String>): Set<String> {
        if (ids.isEmpty()) return emptySet()
        val catalog = worldSets.catalog
        return jdbc.query(
            """SELECT e.id, e.canonical_name,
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
                        catalog.isTopCity(countries, identities, setOf(rs.getString("canonical_name")))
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

internal inline fun <T> analyticsPhase(observer: BiConsumer<String, Long>?, phase: String, read: () -> T): T {
    if (observer == null) return read()
    val start = System.nanoTime()
    val result = read()
    observer.accept(phase, System.nanoTime() - start)
    return result
}

private fun flightDistance(row: OverviewFlightRead): Double? = FlightDistanceCalculator.tryGreatCircleKm(
    row.origin?.latitude, row.origin?.longitude, row.destination?.latitude, row.destination?.longitude,
)

/** One authoritative departure interval for both full item evidence and the lean Overview endpoint read. */
private inline fun <T> withDepartureBounds(
    row: OverviewFlightRead, precision: AnalyticsDatePrecision,
    block: (java.time.LocalDate, java.time.LocalDate) -> T,
): T = when (precision) {
    AnalyticsDatePrecision.MONTH, AnalyticsDatePrecision.YEAR -> {
        val start = checkNotNull(row.departureSpanStart)
        val end = checkNotNull(row.departureSpanEnd)
        check(start <= end)
        block(start, end)
    }
    AnalyticsDatePrecision.EXACT_INSTANT, AnalyticsDatePrecision.DATE_ONLY -> block(row.departureDate, row.departureDate)
    else -> error("Unsupported flight precision")
}

internal data class OverviewAirportCounts(
    val movements: Map<UUID, Int>,
    val years: Set<Int>,
    val iataById: Map<UUID, String>,
)

/** Overview has only lifetime/year/through selectors. Process the same canonical endpoint bounds
 * without allocating full flight and per-endpoint source DTOs that this reader never returns. */
internal fun overviewAirportCounts(flightRead: CountryFlightOverview, period: AnalyticsPeriod): OverviewAirportCounts {
    val movements = mutableMapOf<UUID, Int>()
    val years = mutableSetOf<Int>()
    val iataById = mutableMapOf<UUID, String>()
    val lifetime = period is AnalyticsPeriod.Lifetime
    fun add(id: UUID, start: java.time.LocalDate?, end: java.time.LocalDate?) {
        if (start == null || end == null) {
            if (lifetime && id !in movements) movements[id] = 0
            return
        }
        for (y in maxOf(1900, start.year)..minOf(2200, end.year)) years.add(y)
        val inside = when (period) {
            AnalyticsPeriod.Lifetime -> true
            is AnalyticsPeriod.Year -> start.year == period.year && end.year == period.year
            // The full reader's effective range starts at the earliest dated endpoint,
            // so no known endpoint can start earlier than that bound.
            is AnalyticsPeriod.Through -> end.year <= period.year
            is AnalyticsPeriod.Range -> start.toKotlinLocalDate() >= period.from && end.toKotlinLocalDate() <= period.to
            else -> error("Unsupported Overview period")
        }
        if (inside) movements[id] = (movements[id] ?: 0) + 1
    }
    for (row in flightRead.flights) {
        checkNotNull(row.flightId)
        row.origin?.let { iataById[it.id] = it.iata }
        row.destination?.let { iataById[it.id] = it.iata }
        val precision = AnalyticsDatePrecision.valueOf(row.timePrecision)
        withDepartureBounds(row, precision) { start, end ->
            add(checkNotNull(row.originAirportId), start, end)
            row.destinationAirportId?.let { id ->
                if (precision == AnalyticsDatePrecision.EXACT_INSTANT || precision == AnalyticsDatePrecision.DATE_ONLY) {
                    add(id, row.arrivalDate, row.arrivalDate)
                } else add(id, start, end)
            }
        }
    }
    return OverviewAirportCounts(movements, years, iataById)
}

internal fun analyticsFlight(row: OverviewFlightRead, distance: Double? = flightDistance(row)): AnalyticsFlight =
    analyticsFlight(row, distance, null)

internal fun analyticsFlight(
    row: OverviewFlightRead, distance: Double?, airportKeys: MutableMap<UUID, String>?,
): AnalyticsFlight {
    fun airportKey(id: UUID): String = airportKeys?.getOrPut(id) { id.toString() } ?: id.toString()
    val precision = AnalyticsDatePrecision.valueOf(row.timePrecision)
    val span = withDepartureBounds(row, precision) { start, end ->
        if (start == end) WrappedSpan.day(start.toKotlinLocalDate())
        else WrappedSpan(start.toKotlinLocalDate(), end.toKotlinLocalDate())
    }
    val minutes = if (precision == AnalyticsDatePrecision.EXACT_INSTANT && row.coherentDuration && row.departure != null && row.arrival != null) {
        Duration.between(row.departure, row.arrival).toMinutes().takeIf { it in 0..Int.MAX_VALUE.toLong() }?.toInt()
    } else null
    return AnalyticsFlight(
        checkNotNull(row.flightId).toString(), span, precision,
        airportKey(checkNotNull(row.originAirportId)), row.destinationAirportId?.let { airportKey(it) },
        distance.takeIf { row.destinationAirportId != null }, minutes, row.flightNumber, row.origin?.iata, row.destination?.iata, row.diverted,
    )
}

data class AnalyticsSnapshot(val facts: AnalyticsFacts, val preferencesVersion: String)

/** Materialize source dates by the typed fact ID, never by Because.occurredOn or a derived latest date. */
internal fun analyticsEvidence(
    flightRead: CountryFlightOverview,
    flights: List<AnalyticsFlight>,
    projection: FootprintProjection,
): List<AnalyticsEvidence> = airportAnalyticsEvidence(flightRead, flights) +
    placeEvidence(CountrySourceProjection(projection.facts, projection.result))

internal fun placeEvidence(projection: CountrySourceProjection): List<AnalyticsEvidence> = buildList<AnalyticsEvidence> {
    val sourceDates = buildMap<Pair<EvidenceSourceKind, String>, AnalyticsFactDate> {
        projection.facts.visits.forEach { put(EvidenceSourceKind.DIRECT_VISIT to it.id, visitFactDate(it)) }
        projection.facts.stops.forEach { put(EvidenceSourceKind.TRIP_STOP to it.id, stopFactDate(it)) }
        projection.facts.achievements.forEach {
            put(EvidenceSourceKind.ATTRACTION_ACHIEVEMENT to it.id, AnalyticsFactDate(it.occurredOn?.let { day -> WrappedSpan.day(day) }, it.occurredOn != null))
        }
    }
    fun emit(entity: String, kind: AnalyticsKind, because: Because) {
        if (because.sourceKind == EvidenceSourceKind.FLIGHT) return // canonical landing reader below
        for (sourceId in projection.sourceIds(because)) {
            val date = sourceDates[because.sourceKind to sourceId] ?: continue
            add(AnalyticsEvidence(entity, kind, date.span, date.span != null && date.exactDays,
                AnalyticsSource(kind, sourceId, because.sourceKind)))
        }
    }
    projection.result.cities.forEach { (id, reasons) -> reasons.forEach { emit(id, AnalyticsKind.CITY, it) } }
    projection.result.places.forEach { (id, reasons) -> reasons.forEach { emit(id, AnalyticsKind.SIGHT, it) } }
}.distinctBy { Triple(it.entityId, it.kind, it.source) }

/** Endpoint dates are independent of departure-year flight selection, including New Year arrivals. */
internal fun airportAnalyticsEvidence(flightRead: CountryFlightOverview, flights: List<AnalyticsFlight>): List<AnalyticsEvidence> = buildList<AnalyticsEvidence> {
    // Both callers map the same ordered eligible segments, including circular routes.
    check(flights.size == flightRead.flights.size)
    flights.forEachIndexed { index, flight ->
        val row = flightRead.flights[index]
        val exact = flight.datePrecision == AnalyticsDatePrecision.EXACT_INSTANT || flight.datePrecision == AnalyticsDatePrecision.DATE_ONLY
        val arrival = when (flight.datePrecision) {
            AnalyticsDatePrecision.EXACT_INSTANT, AnalyticsDatePrecision.DATE_ONLY ->
                row.arrivalDate?.toKotlinLocalDate()?.let { WrappedSpan.day(it) }
            else -> flight.departureSpan
        }
        val source = AnalyticsSource(AnalyticsKind.AIRPORT, flight.segmentId, EvidenceSourceKind.FLIGHT)
        add(AnalyticsEvidence(flight.originAirportId, AnalyticsKind.AIRPORT, flight.departureSpan, exact, source))
        // Same airport is still two movements, not one deduplicated entity/source pair.
        flight.destinationAirportId?.let { id ->
            add(AnalyticsEvidence(id, AnalyticsKind.AIRPORT, arrival, exact && arrival != null, source))
        }

    }
}
