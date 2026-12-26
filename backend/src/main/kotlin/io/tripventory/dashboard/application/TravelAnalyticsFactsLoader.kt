package io.tripventory.dashboard.application

import io.tripventory.countries.application.*
import io.tripventory.dashboard.infrastructure.jdbc.AnalyticsCatalog
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.geography.application.ContinentCatalogLoader
import io.tripventory.shared.domain.FlightDistanceCalculator
import io.tripventory.shared.domain.analytics.*
import io.tripventory.shared.domain.footprint.Because
import io.tripventory.shared.domain.footprint.DirectVisitFact
import io.tripventory.shared.domain.wrapped.WrappedSpan
import kotlinx.datetime.LocalDate
import kotlinx.datetime.toKotlinLocalDate
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Duration
import java.util.UUID
import kotlin.math.roundToInt

data class AnalyticsSnapshot(
    val facts: AnalyticsFacts,
    val flights: CountryFlightOverview,
    val catalog: OverviewCountryCatalog,
    val options: CountryCountingOptions,
)

@Service
@Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
class TravelAnalyticsFactsLoader(
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService,
    private val catalog: AnalyticsCatalog,
) {
    private val continents = ContinentCatalogLoader.loadResource()

    fun load(userId: UUID): AnalyticsFacts = snapshot(userId).facts

    fun snapshot(userId: UUID, language: String? = null, observer: ((String, Long) -> Unit)? = null): AnalyticsSnapshot {
        var started = System.nanoTime()
        fun phase(name: String) {
            observer?.invoke(name, System.nanoTime() - started)
            started = System.nanoTime()
        }
        val (options, overview) = countries.overviewFlights(userId)
        phase("flight-read")
        val (inputs, result) = footprint.analyticsProjection(userId, options.allowManualCountryMarking)
        val dates = buildMap {
            inputs.visits.forEach { put(it.id, it.interval()) }
            inputs.stops.forEach {
                put(it.id, Interval(span(it.startsOn, it.endsOn), it.ownDates))
            }
            inputs.achievements.forEach { put(it.id, Interval(it.occurredOn?.let(WrappedSpan::day), true)) }
        }
        val memberships = catalog.memberships(result.places.keys + result.cities.keys + result.territorialUnits.keys)
        val evidence = mutableListOf<AnalyticsEvidence>()
        fun credit(id: String, kind: AnalyticsKind, reasons: List<Because>) {
            reasons.distinctBy { it.sourceId }.forEach { reason ->
                val date = dates.getValue(reason.sourceId)
                evidence += AnalyticsEvidence(id, kind, date.span, date.exact, AnalyticsSource(kind, reason.sourceId))
            }
        }
        memberships.forEach { (id, sets) ->
            val reasons = result.places[id] ?: result.cities[id] ?: result.territorialUnits.getValue(id)
            if ("WORLD_UNESCO" in sets) credit(id, AnalyticsKind.UNESCO, reasons)
            if ("TOP_1000_SIGHTS" in sets) credit(id, AnalyticsKind.SIGHT, reasons)
            if (id in result.cities && ("WORLD_CAPITALS" in sets || "TOP_CITIES_250" in sets)) {
                credit(id, AnalyticsKind.CITY, reasons)
            }
        }
        phase("non-flight-sources")
        val routes = mutableMapOf<Pair<UUID, UUID>, Int?>()
        val arrivals = mutableMapOf<UUID, Interval>()
        val flights = overview.flights.map { row ->
            val id = checkNotNull(row.flightId)
            val origin = checkNotNull(row.origin)
            val destination = checkNotNull(row.destination)
            val precision = AnalyticsDatePrecision.valueOf(row.timePrecision)
            val coarse = precision == AnalyticsDatePrecision.MONTH || precision == AnalyticsDatePrecision.YEAR
            val departure = if (coarse) WrappedSpan(
                checkNotNull(row.departureSpanStart).toKotlinLocalDate(), checkNotNull(row.departureSpanEnd).toKotlinLocalDate()
            ) else WrappedSpan.day(row.departureDate.toKotlinLocalDate())
            val arrival = if (precision == AnalyticsDatePrecision.EXACT_INSTANT) {
                WrappedSpan.day(row.arrivalDate.toKotlinLocalDate())
            } else departure
            arrivals[id] = Interval(arrival, !coarse)
            val source = AnalyticsSource(AnalyticsKind.AIRPORT, id.toString())
            val distance = routes.getOrPut(origin.id to destination.id) {
                FlightDistanceCalculator.tryGreatCircleKm(
                    origin.latitude, origin.longitude, destination.latitude, destination.longitude
                )?.roundToInt()
            }
            val minutes = if (row.departure != null && row.arrival != null) {
                Duration.between(row.departure, row.arrival).toMinutes().coerceAtLeast(0).toInt()
            } else null
            val flight = AnalyticsFlight(source.id, departure, precision, origin.id.toString(), destination.id.toString(),
                distance, minutes, row.flightNumber)
            evidence += AnalyticsEvidence(flight.originAirportId, source.kind, departure, !coarse, source)
            evidence += AnalyticsEvidence(flight.destinationAirportId, source.kind, arrival, !coarse, source)
            flight
        }
        phase("flight-summary")
        val stays = overview.landings.filter { it.counted }
        val roots = result.territorialUnits.keys.toMutableSet()
        stays.forEach { roots += (it.constituentId ?: it.countryId).toString() }
        val reachable = catalog.countriesFrom(roots, options.countIntegralOverseasInSovereign)
        val candidates = result.countedCountries.mapTo(mutableSetOf(), UUID::fromString)
        val stayCountries = stays.map { (it.constituentId ?: it.countryId).toString() }.distinct().associateWith { unit ->
            reachable.getValue(unit).map(UUID::fromString).also { candidates.addAll(it) }
        }
        val selection = countries.overviewCountries(userId, language, options, overview.landings, candidates,
            includeStoredVisits = false, readLifetimeLastVisit = false)
        val included = selection.countries.associateBy { it.geoEntityId }
        included.forEach { (id, country) ->
            val key = id.toString()
            val reasons = result.territorialUnits[key].orEmpty().filter { reason ->
                val origin = reason.path.first { it in result.territorialUnits }
                key in reachable.getValue(origin) && (country.isoAlpha2 != "EH" ||
                    options.countWesternSaharaCityVisits || reason.path.first() !in result.cities)
            }
            credit(key, AnalyticsKind.COUNTRY, reasons)
        }
        stays.forEach { landing ->
            val date = arrivals.getValue(landing.flightId)
            fun stay(id: UUID) {
                if (id in included) evidence += AnalyticsEvidence(id.toString(), AnalyticsKind.COUNTRY, date.span,
                    date.exact, AnalyticsSource(AnalyticsKind.AIRPORT, landing.flightId.toString()))
            }
            stayCountries.getValue((landing.constituentId ?: landing.countryId).toString()).forEach(::stay)
        }
        val regions = selection.countries.associate {
            it.geoEntityId.toString() to setOfNotNull(it.isoAlpha3?.let(continents::assignmentOf)?.productContinent?.name)
        }
        phase("country-catalog")
        return AnalyticsSnapshot(AnalyticsFacts(evidence, flights, regions), overview, selection, options)
    }

    private data class Interval(val span: WrappedSpan?, val exact: Boolean)

    private fun span(start: LocalDate?, end: LocalDate?) =
        if (start != null && end != null && start <= end) WrappedSpan(start, end) else null

    private fun DirectVisitFact.interval(): Interval {
        val day = occurredOn ?: return Interval(null, false)
        return when (precision) {
            "EXACT_DAY", "DATE_ONLY", "EXACT_INSTANT" -> Interval(WrappedSpan.day(day), true)
            "DATE_RANGE" -> Interval(span(day, endsOn), true)
            "MONTH" -> Interval(WrappedSpan.month(day.year, day.monthNumber), false)
            "YEAR" -> Interval(WrappedSpan.year(day.year), false)
            "YEAR_RANGE", "MONTH_RANGE", "SEASON", "DECADE" -> Interval(span(day, endsOn), false)
            else -> Interval(null, false)
        }
    }
}
