package io.tripventory.dashboard.application

import io.tripventory.countries.application.CountryCatalogService
import io.tripventory.footprint.application.UserFootprintService
import io.tripventory.shared.domain.CountryRarity
import io.tripventory.shared.domain.FlightDistanceCalculator
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Service
import java.time.DateTimeException
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID

data class OverviewStatsCountry(
    val isoAlpha2: String?,
    val name: String,
    val flagEmoji: String?,
    val geoEntityId: UUID? = null,
    val mapKey: String? = null,
    val flagAssetKey: String? = null,
    val annualVisitors: Long? = null,
    val lastVisitedOn: String? = null,
    val isoAlpha3: String? = null,
    val categoryCodes: List<String> = emptyList(),
    /** IATA codes of the airports the user has landed at in this country, so the client can pick the flights that involve it. */
    val airportIatas: List<String> = emptyList(),
    val population: Long? = null,
    val safetyLevel: Int? = null,
    /** How many times the user visited it in the period (counted landings; at least 1 for a visited country). */
    val visits: Int = 1
)

data class OverviewStats(
    /** Calendar year of the figures, or null for all time. */
    val year: Int?,
    /** Era scrubber: cumulative figures up to and including this year (undated trips and visits excluded), or null. */
    val through: Int? = null,
    val availableYears: List<Int>,
    val visitedCountries: Int,
    val totalCountries: Int,
    val worldPercent: Double,
    val countries: List<OverviewStatsCountry>,
    val flights: Int,
    val distanceKm: Double,
    val airports: Int,
    val minutesInAir: Long,
    val airlines: Int,
    /** Always 12 entries: the months of the selected year, or the same month summed over every year for all time. */
    val monthly: List<OverviewMonth> = emptyList(),
    val longestFlight: OverviewFlightHighlight? = null,
    val shortestFlight: OverviewFlightHighlight? = null,
    val topAirport: OverviewTop? = null,
    val topRoute: OverviewTop? = null,
    val topAirline: OverviewTop? = null
)

/**
 * Figures for the Overview strip under the map. Flights counted are the flown ones (COMPLETED, DIVERTED); a flight belongs to the
 * calendar year of its effective departure in the caller's time zone (same policy as the other statistics). Distance is the
 * airport-to-airport great-circle estimate; time in air is effective arrival minus effective departure. Countries follow the
 * user's counting rules (listed rarest first by estimated tourist arrivals): all time uses the visited countries, a single year only those reached that year by a counted landing, a dated trip stop or a dated visit (undated trips and visits count for all time only).
 * With `through` (the Era scrubber) everything is cumulative: every flight, landing, trip stop and visit dated in that year or
 * earlier counts, so the map and tiles show the world as it stood at the end of that year; undated items still count for all time only.
 */
@Service
class OverviewStatsService(
    private val jdbc: JdbcTemplate,
    private val countries: CountryCatalogService,
    private val footprint: UserFootprintService
) {
    fun stats(userId: UUID, requestedTimeZone: String?, year: Int?, acceptLanguage: String?, through: Int? = null): OverviewStats {
        require(year == null || year in 1900..2200) { "Year must be between 1900 and 2200" }
        require(through == null || through in 1900..2200) { "Through year must be between 1900 and 2200" }
        require(year == null || through == null) { "Use either year or through, not both" }
        // Which calendar years the figures cover: all (null period), exactly [year], or every year up to [through].
        val inPeriod: (Int?) -> Boolean = when {
            year != null -> { y -> y == year }
            through != null -> { y -> y != null && y <= through }
            else -> { _ -> true }
        }
        val allTime = year == null && through == null
        val zone = zone(requestedTimeZone)
        val flown = jdbc.query(
            """SELECT COALESCE(f.actual_departure_at, f.scheduled_departure_at) AS dep,
                      COALESCE(f.actual_arrival_at, f.scheduled_arrival_at) AS arr,
                      f.origin_airport_id, dest.geo_entity_id AS dest_id,
                      o.current_iata_code AS o_iata, dest.current_iata_code AS d_iata,
                      o.latitude AS o_lat, o.longitude AS o_lon, dest.latitude AS d_lat, dest.longitude AS d_lon,
                      UPPER(COALESCE(NULLIF(f.operating_carrier_code, ''), NULLIF(f.marketing_carrier_code, ''),
                                     SUBSTRING(f.flight_number FROM 1 FOR 2))) AS carrier
                 FROM activity a
                 JOIN flight_activity f ON f.activity_id = a.id AND f.time_precision = 'EXACT_INSTANT'
                 JOIN airport_detail o ON o.geo_entity_id = f.origin_airport_id
                 JOIN airport_detail dest ON dest.geo_entity_id = COALESCE(f.actual_destination_airport_id, f.destination_airport_id)
                WHERE a.user_id = ? AND a.deleted_at IS NULL AND a.status <> 'SOFT_DELETED'
                  AND f.flight_status IN ('COMPLETED', 'DIVERTED')""".trimIndent(),
            { rs, _ ->
                FlownFlight(
                    departure = rs.getTimestamp("dep").toInstant(),
                    arrival = rs.getTimestamp("arr").toInstant(),
                    originId = rs.getObject("origin_airport_id", UUID::class.java),
                    destinationId = rs.getObject("dest_id", UUID::class.java),
                    originIata = rs.getString("o_iata")?.trim()?.uppercase().orEmpty(),
                    destinationIata = rs.getString("d_iata")?.trim()?.uppercase().orEmpty(),
                    km = FlightDistanceCalculator.tryGreatCircleKm(
                        num(rs.getObject("o_lat")), num(rs.getObject("o_lon")),
                        num(rs.getObject("d_lat")), num(rs.getObject("d_lon"))
                    ) ?: 0.0,
                    carrier = rs.getString("carrier")?.takeIf(String::isNotBlank)
                )
            },
            userId
        )
        val sources = footprint.nonFlightSources(userId)
        val years = (flown.map { it.departure.atZone(zone).year } + sources.values.flatMap { list -> list.mapNotNull { it.occurredOn?.year } })
            .distinct().sortedDescending()
        val selected = if (allTime) flown else flown.filter { inPeriod(it.departure.atZone(zone).year) }

        val progress = countries.progress(userId, acceptLanguage)
        val included = progress.categoryProgress.filter { it.included }.map { it.code }.toSet()
        val counting = progress.countries.filter { it.counts(included) }
        val landings = countries.flightLandings(userId)
        // Only airports reached in the period, so the rarity filter never keeps a route to an airport first used later.
        val airportsByCountry = landings.filter { !it.destinationIata.isNullOrBlank() && (allTime || inPeriod(landingYear(it.arrivedOn))) }
            .flatMap { landing -> landing.countryEntityIds.map { it to landing.destinationIata!!.trim().uppercase() } }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, iatas) -> iatas.distinct().sorted() }
        // Trips and visits count alongside flights; an undated trip or visit only counts for "all time".
        val sourceVisits = sources.mapValues { (_, list) -> list.count { allTime || inPeriod(it.occurredOn?.year) } }
            .mapKeys { UUID.fromString(it.key) }
        val visited = if (allTime) {
            counting.filter { it.visited || (sourceVisits[it.geoEntityId] ?: 0) > 0 }
        } else {
            val ids = landings.filter { it.counted && inPeriod(landingYear(it.arrivedOn)) }.flatMap { it.countryEntityIds }.toSet() +
                sourceVisits.filterValues { it > 0 }.keys
            counting.filter { it.geoEntityId in ids }
        }.distinctBy { it.geoEntityId }
        val flightVisits = landings.filter { it.counted && (allTime || inPeriod(landingYear(it.arrivedOn))) }
            .flatMap { it.countryEntityIds }.groupingBy { it }.eachCount()
        val total = counting.distinctBy { it.geoEntityId }.size
        // In the Era view the last visit is the latest one up to the chosen year, never a later one.
        val lastInPeriod: Map<UUID, String> = if (through == null) emptyMap() else {
            val fromFlights = landings.filter { it.counted && inPeriod(landingYear(it.arrivedOn)) }
                .flatMap { landing -> landing.countryEntityIds.map { it to landing.arrivedOn.take(10) } }
            val fromSources = sources.flatMap { (id, list) ->
                list.mapNotNull { source -> source.occurredOn?.takeIf { inPeriod(it.year) }?.let { UUID.fromString(id) to it.toString() } }
            }
            (fromFlights + fromSources).groupBy({ it.first }, { it.second }).mapValues { (_, dates) -> dates.max() }
        }

        return OverviewStats(
            year = year,
            through = through,
            availableYears = years,
            visitedCountries = visited.size,
            totalCountries = total,
            worldPercent = if (total == 0) 0.0 else Math.round(visited.size * 1000.0 / total) / 10.0,
            countries = CountryRarity.rarestFirst(visited, { it.annualVisitors }, { it.name }).map {
                OverviewStatsCountry(
                    isoAlpha2 = it.isoAlpha2, name = it.name, flagEmoji = it.flagEmoji, geoEntityId = it.geoEntityId, mapKey = it.mapKey,
                    flagAssetKey = it.flagAssetKey, annualVisitors = it.annualVisitors,
                    lastVisitedOn = if (through == null) it.lastVisitedOn else lastInPeriod[it.geoEntityId],
                    isoAlpha3 = it.isoAlpha3, categoryCodes = it.categoryCodes,
                    airportIatas = airportsByCountry[it.geoEntityId].orEmpty(), population = it.population, safetyLevel = it.safetyLevel,
                    visits = ((flightVisits[it.geoEntityId] ?: 0) + (sourceVisits[it.geoEntityId] ?: 0)).coerceAtLeast(1)
                )
            },
            flights = selected.size,
            distanceKm = selected.sumOf { it.km },
            airports = selected.flatMap { listOf(it.originId, it.destinationId) }.distinct().size,
            minutesInAir = selected.sumOf { Duration.between(it.departure, it.arrival).toMinutes().coerceAtLeast(0) },
            airlines = selected.mapNotNull { it.carrier }.distinct().size,
            monthly = OverviewHighlights.monthly(selected, zone),
            longestFlight = OverviewHighlights.longest(selected, zone),
            shortestFlight = OverviewHighlights.shortest(selected, zone),
            topAirport = OverviewHighlights.topAirport(selected),
            topRoute = OverviewHighlights.topRoute(selected),
            topAirline = OverviewHighlights.topAirline(selected)
        )
    }

    private fun landingYear(arrivedOn: String): Int? = arrivedOn.substringBefore('-').toIntOrNull()

    private fun num(value: Any?): Double? = (value as? Number)?.toDouble()

    private fun zone(requested: String?): ZoneId {
        val trimmed = requested?.trim()
        if (trimmed.isNullOrEmpty()) return ZoneOffset.UTC
        require(trimmed.length <= 80) { "Time zone identifier is too long" }
        return try { ZoneId.of(trimmed) } catch (_: DateTimeException) { throw IllegalArgumentException("Unsupported IANA time zone: $trimmed") }
    }
}
