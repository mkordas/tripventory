package io.tripventory.shared.domain.wrapped

import io.tripventory.shared.domain.RarityTier
import kotlinx.datetime.LocalDate
import kotlin.math.roundToInt

/**
 * Pure, deterministic slide builders for the annual Wrapped deck (TV-1138).
 * Annual totals come from [WrappedAnnualInput] (server travel analytics), including
 * DATE_ONLY, MONTH, and YEAR flights. Optional timed highlights are added with
 * their privacy class preserved so redaction hides names, dates, and flight numbers.
 */
internal object WrappedAnnualSlides {
    private const val EARTH_CIRCUMFERENCE_KM = 40_075.0
    private const val MOON_KM = 384_400.0

    private fun fig(key: String, value: WrappedValue, notes: List<WrappedNote> = emptyList()) =
        WrappedLine(key, value, WrappedLineKind.FIGURE, notes = notes)

    private fun name(key: String, text: String, detail: String? = null, notes: List<WrappedNote> = emptyList()) =
        WrappedLine(key, WrappedValue.Text(text), WrappedLineKind.NAME, detail, notes)

    private fun counted(n: Int, unitKey: String) = WrappedNote(WrappedValue.Counted(n.toLong(), unitKey))

    private fun route(f: WrappedFlight) = "${f.originCode} → ${f.destinationCode}"

    private fun codes(flights: List<WrappedFlight>) = flights.flatMap { listOf(it.originCode, it.destinationCode) }

    private fun <T> topBy(items: List<T>, key: (T) -> String?): Pair<String, Int>? =
        items.mapNotNull(key).groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .firstOrNull()?.toPair()

    private fun rarestAirport(codes: Set<String>, airports: Map<String, WrappedAirport>): WrappedAirport? =
        codes.mapNotNull { airports[it] }.filter { it.tier != null }
            .maxWithOrNull(compareBy<WrappedAirport> { it.tier!!.ordinal }.thenByDescending { it.code })

    private fun hasDiscoveries(annual: WrappedAnnualInput): Boolean =
        annual.newCountries > 0 || annual.newAirports > 0 || annual.newCities > 0 ||
            annual.newUnesco > 0 || annual.newSights > 0 || annual.newContinents > 0

    private fun withCoverage(value: WrappedValue, coverage: WrappedMetricCoverage): WrappedValue =
        if (coverage.state == WrappedCoverageState.PARTIAL) WrappedValue.AtLeast(value) else value

    fun passport(
        annual: WrappedAnnualInput,
        flights: List<WrappedFlight>,
        airports: Map<String, WrappedAirport>
    ): WrappedSlide? {
        if (annual.flights == 0 && annual.countries == 0 && annual.airports == 0 && !hasDiscoveries(annual)) {
            return null
        }
        val visited = codes(flights).toSet()
        val rarest = rarestAirport(visited, airports)
        val measured = flights.filter { it.distanceKm != null }
        val longest = measured.maxWithOrNull(compareBy<WrappedFlight> { it.distanceKm!! }.thenByDescending { route(it) })
        val shortest = if (measured.size >= 2) {
            measured.minWithOrNull(compareBy<WrappedFlight> { it.distanceKm!! }.thenBy { route(it) })
        } else null
        val busiest = flights.groupingBy { it.year to it.month }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<Pair<Int, Int>, Int>> { it.value }
                .thenBy { it.key.first }.thenBy { it.key.second })
            .firstOrNull()
        val airportCount = if (annual.airports > 0) annual.airports else visited.size

        val lines = buildList {
            add(WrappedLine("wrapped.line.year", WrappedValue.Year(annual.period), WrappedLineKind.DATE))
            if (annual.flights > 0) {
                add(fig("wrapped.line.flights", WrappedValue.Count(annual.flights.toLong())))
            }
            if (annual.countries > 0) {
                val newNotes = if (annual.newCountries > 0) {
                    listOf(counted(annual.newCountries, "wrapped.note.new_count"))
                } else emptyList()
                add(fig("wrapped.line.countries_visited", WrappedValue.Count(annual.countries.toLong()), newNotes))
            }
            if (annual.distanceKm > 0 && annual.distanceCoverage.state != WrappedCoverageState.UNAVAILABLE) {
                add(fig("wrapped.line.distance", withCoverage(WrappedValue.Kilometres(annual.distanceKm), annual.distanceCoverage)))
                if (annual.distanceKm >= 1000) {
                    add(
                        fig(
                            "wrapped.line.earth_laps",
                            withCoverage(WrappedValue.Decimal(annual.distanceKm / EARTH_CIRCUMFERENCE_KM), annual.distanceCoverage)
                        )
                    )
                }
            }
            if (annual.minutesInAir > 0 && annual.minutesCoverage.state != WrappedCoverageState.UNAVAILABLE) {
                add(fig("wrapped.line.time_in_air", withCoverage(WrappedValue.Duration(annual.minutesInAir), annual.minutesCoverage)))
            }
            if (airportCount > 0) {
                add(fig("wrapped.line.airports", WrappedValue.Count(airportCount.toLong())))
            }
            val airlines = flights.mapNotNull { it.airline }.toSet()
            if (airlines.isNotEmpty()) add(fig("wrapped.line.airlines", WrappedValue.Count(airlines.size.toLong())))
            val types = flights.mapNotNull { it.aircraftType }.toSet()
            if (types.isNotEmpty()) add(fig("wrapped.line.aircraft_types", WrappedValue.Count(types.size.toLong())))
            if (longest != null) {
                add(
                    name(
                        "wrapped.line.longest_flight",
                        route(longest),
                        notes = listOfNotNull(
                            WrappedNote(WrappedValue.Kilometres(longest.distanceKm!!.toLong())),
                            longest.flightNumber?.let { WrappedNote(WrappedValue.Text(it), WrappedLineKind.FLIGHT_NUMBER) }
                        )
                    )
                )
            }
            if (shortest != null) {
                add(
                    name(
                        "wrapped.line.shortest_flight",
                        route(shortest),
                        notes = listOf(WrappedNote(WrappedValue.Kilometres(shortest.distanceKm!!.toLong())))
                    )
                )
            }
            if (busiest != null && flights.size >= 2) {
                add(
                    WrappedLine(
                        "wrapped.line.busiest_month",
                        WrappedValue.Month(busiest.key.second, null),
                        WrappedLineKind.DATE,
                        notes = listOf(counted(busiest.value, "wrapped.note.flights"))
                    )
                )
            }
            topBy(flights) { route(it) }?.takeIf { it.second >= 2 }?.let {
                add(name("wrapped.line.top_route", it.first, notes = listOf(counted(it.second, "wrapped.note.flights"))))
            }
            topBy(codes(flights)) { it }?.takeIf { it.second >= 2 }?.let { (code, n) ->
                val a = airports[code]
                add(name("wrapped.line.most_visited_airport", a?.name ?: code, a?.place, listOf(counted(n, "wrapped.note.visits"))))
            }
            rarest?.let { add(name("wrapped.line.rarest_airport", it.name, it.place)) }
        }
        return WrappedSlide(WrappedSlideKind.YEAR_PASSPORT, tier = rarest?.tier, lines = lines)
    }

    fun yearDiscoveries(annual: WrappedAnnualInput?): WrappedSlide? {
        if (annual == null) return null
        val caption = listOf(WrappedNote(WrappedValue.TextKey("wrapped.slide.year_discoveries.caption")))
        val discoveryLines = buildList {
            if (annual.newCountries > 0) {
                add(fig("wrapped.slide.year_discoveries.countries", WrappedValue.Count(annual.newCountries.toLong()), caption))
            }
            if (annual.newAirports > 0) {
                add(fig("wrapped.slide.year_discoveries.airports", WrappedValue.Count(annual.newAirports.toLong()), caption))
            }
            if (annual.newCities > 0) {
                add(fig("wrapped.slide.year_discoveries.cities", WrappedValue.Count(annual.newCities.toLong()), caption))
            }
            if (annual.newUnesco > 0) {
                add(fig("wrapped.slide.year_discoveries.unesco", WrappedValue.Count(annual.newUnesco.toLong()), caption))
            }
            if (annual.newSights > 0) {
                add(fig("wrapped.slide.year_discoveries.sights", WrappedValue.Count(annual.newSights.toLong()), caption))
            }
            if (annual.newContinents > 0) {
                add(fig("wrapped.slide.year_discoveries.continents", WrappedValue.Count(annual.newContinents.toLong()), caption))
            }
        }
        if (discoveryLines.isEmpty()) return null
        val startDate = annual.recordsStart?.let { raw ->
            runCatching { LocalDate.parse(raw.take(10)) }.getOrNull()
        }?.takeIf { it.year == annual.period }
        val lines = buildList {
            add(WrappedLine("wrapped.line.year", WrappedValue.Year(annual.period), WrappedLineKind.DATE))
            if (startDate != null) {
                add(
                    WrappedLine(
                        "wrapped.slide.year_discoveries.records_start",
                        WrappedValue.Month(startDate.monthNumber, startDate.year),
                        WrappedLineKind.DATE
                    )
                )
            }
            addAll(discoveryLines)
        }
        return WrappedSlide(WrappedSlideKind.YEAR_DISCOVERIES, lines = lines)
    }

    fun yearVsLast(annual: WrappedAnnualInput?): WrappedSlide? {
        val cmp = annual?.comparison ?: return null
        if (cmp.noEarlierRecords) return null
        val earlierFlights = (annual.flights - cmp.flights).coerceAtLeast(0)
        val earlierCountries = (annual.countries - cmp.countries).coerceAtLeast(0)
        val earlierNewCountries = (annual.newCountries - cmp.newCountries).coerceAtLeast(0)
        val earlierNewAirports = (annual.newAirports - cmp.newAirports).coerceAtLeast(0)
        val flightsDeltaText = if (earlierFlights > 0) {
            val change = ((annual.flights - earlierFlights) * 100.0 / earlierFlights).roundToInt()
            when {
                change > 0 -> "+$change%"
                change < 0 -> "-${-change}%"
                else -> "0%"
            }
        } else {
            val diff = annual.flights - earlierFlights
            when {
                diff > 0 -> "+$diff"
                diff < 0 -> "$diff"
                else -> "0"
            }
        }
        val lines = buildList {
            if (annual.flights > 0 || earlierFlights > 0) {
                add(fig("wrapped.line.yoy_flights", WrappedValue.Text(flightsDeltaText)))
                add(
                    fig(
                        "wrapped.line.flights",
                        WrappedValue.Count(annual.flights.toLong()),
                        listOf(counted(earlierFlights, "wrapped.note.year_before"))
                    )
                )
            }
            if (annual.countries > 0 || earlierCountries > 0) {
                add(
                    fig(
                        "wrapped.line.countries_visited",
                        WrappedValue.Count(annual.countries.toLong()),
                        listOf(counted(earlierCountries, "wrapped.note.year_before"))
                    )
                )
            }
            if (annual.newCountries > 0 || earlierNewCountries > 0) {
                add(
                    fig(
                        "wrapped.slide.year_discoveries.countries",
                        WrappedValue.Count(annual.newCountries.toLong()),
                        listOf(counted(earlierNewCountries, "wrapped.note.year_before"))
                    )
                )
            }
            if (annual.newAirports > 0 || earlierNewAirports > 0) {
                add(
                    fig(
                        "wrapped.slide.year_discoveries.airports",
                        WrappedValue.Count(annual.newAirports.toLong()),
                        listOf(counted(earlierNewAirports, "wrapped.note.year_before"))
                    )
                )
            }
        }
        return if (lines.isEmpty()) null else WrappedSlide(WrappedSlideKind.YEAR_VS_LAST, lines = lines, timedFlightSubset = false)
    }

    fun distance(annual: WrappedAnnualInput, flights: List<WrappedFlight>): WrappedSlide? {
        if (annual.distanceCoverage.state == WrappedCoverageState.UNAVAILABLE || annual.distanceKm < 1000) return null
        val km = annual.distanceKm
        val partial = annual.distanceCoverage.state == WrappedCoverageState.PARTIAL
        val measured = flights.filter { it.distanceKm != null }
        val longest = measured.maxOfOrNull { it.distanceKm!! }?.toLong()
        val flightCount = annual.flights.takeIf { it > 0 }
        return WrappedSlide(
            WrappedSlideKind.DISTANCE,
            lines = buildList {
                add(fig("wrapped.line.earth_laps", withCoverage(WrappedValue.Decimal(km / EARTH_CIRCUMFERENCE_KM), annual.distanceCoverage)))
                add(fig("wrapped.line.distance", withCoverage(WrappedValue.Kilometres(km), annual.distanceCoverage)))
                add(fig("wrapped.line.moon_trips", withCoverage(WrappedValue.Decimal(km / MOON_KM), annual.distanceCoverage)))
                if (flightCount != null && !partial) {
                    add(fig("wrapped.line.avg_flight", WrappedValue.Kilometres(km / flightCount)))
                }
                if (flightCount != null) {
                    add(fig("wrapped.line.flights", WrappedValue.Count(flightCount.toLong())))
                }
                if (longest != null) {
                    add(fig("wrapped.line.longest_flight", WrappedValue.Kilometres(longest)))
                }
            }
        )
    }
}
