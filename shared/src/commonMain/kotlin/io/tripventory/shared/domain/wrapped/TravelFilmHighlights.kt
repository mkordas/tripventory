package io.tripventory.shared.domain.wrapped

import kotlinx.serialization.Serializable

/**
 * The stories a year can tell besides the whole year. The order is the order in the selector. [SINGLE_FLIGHT] is not chosen by
 * the year: it is the film of the flight whose page is open.
 */
@Serializable
enum class TravelFilmHighlightKind { PEAK_MONTH, LONGEST_FLIGHT, NEW_PLACES, TOP_AIRPORT, TOP_ROUTE, DISTANCE, SINGLE_FLIGHT;

    /** One flight from its start to its end, whatever the reason to show it. */
    val oneFlight: Boolean get() = this == LONGEST_FLIGHT || this == SINGLE_FLIGHT
}

/**
 * What a highlight film says about its legs. Everything that can be counted from the legs is counted from them, so the picture,
 * the panel and the file cannot disagree.
 */
@Serializable
data class TravelFilmHighlight(
    val kind: TravelFilmHighlightKind,
    /** Month of [TravelFilmHighlightKind.PEAK_MONTH], or of a film about one flight when it is known. */
    val month: Int? = null,
    /** Day of a film about one flight, only when the record has one. */
    val day: Int? = null,
    /** The top airport, both ends of the top route, or every new airport in the order of the first flight there. */
    val places: List<TravelFilmPoint> = emptyList(),
    /** Countries whose airports appear for the first time. Null when an earlier airport has no known country, so nobody can tell. */
    val newCountries: List<TravelFilmPoint>? = null,
    /** All recorded flights of the year, so a story can say which part of them it tells. */
    val yearFlights: Int = 0,
)

/** One flight with the facts that choose highlights. Dates stay out of the film of the whole year and out of its file. */
data class TravelFilmFlight(
    val leg: TravelFilmLeg,
    val originCode: String?,
    val destinationCode: String?,
    /** Local month and day of departure; null when the record is less precise. */
    val month: Int? = null,
    val day: Int? = null,
    /** Gate to gate, recorded or scheduled. Only used to order equal flights, never shown. */
    val minutes: Long? = null,
) {
    /** The leg with airport codes, which tell two airports of one city apart. */
    internal val coded: TravelFilmLeg get() = leg.copy(from = leg.from.copy(code = originCode?.filmCode()), to = leg.to.copy(code = destinationCode?.filmCode()))
    internal val codes: List<String> get() = listOfNotNull(originCode?.filmCode(), destinationCode?.filmCode())
}

private val CODE = Regex("[A-Z0-9]{3,4}")
internal fun String.filmCode(): String? = trim().uppercase().takeIf(CODE::matches)
internal val TravelFilmPoint.countryIdentity: String? get() = countryKey ?: country

/**
 * Chooses the highlights that are worth a film of their own. All rules about when a highlight exists live here. A highlight is
 * left out when the year does not support its claim; there are no empty or disabled films.
 */
object TravelFilmHighlights {
    const val EARTH_CIRCUMFERENCE_KM = 40_075.0
    /** Mean distance between the centres of the Earth and the Moon. */
    const val MOON_DISTANCE_KM = 384_400.0
    private const val MIN_PEAK_FLIGHTS = 2
    private const val MIN_AIRPORT_FLIGHTS = 4
    private const val MIN_AIRPORT_CONNECTIONS = 2
    /** There and back is one journey; a third flight makes a habit. */
    private const val MIN_ROUTE_FLIGHTS = 3
    private const val MIN_DISTANCE_FLIGHTS = 3
    private const val MIN_DISTANCE_KM = EARTH_CIRCUMFERENCE_KM / 10

    /**
     * @param flights all qualifying flights of the history by year, each year in film order.
     * @param undatedCodes airports of flights without a usable date. They may have been visited before any year.
     */
    fun plan(films: Map<Int, TravelFilmData>, flights: Map<Int, List<TravelFilmFlight>>, undatedCodes: Set<String> = emptySet()): Map<Int, List<TravelFilmData>> {
        val out = LinkedHashMap<Int, List<TravelFilmData>>()
        val seen = undatedCodes.mapNotNull { it.filmCode() }.toMutableSet()
        val seenCountries = HashSet<String>()
        // A code without a date has no country here, so it could hide an earlier visit to any country.
        var countriesKnown = seen.isEmpty()
        var earlier = false
        for (year in flights.keys.sorted()) {
            val all = flights.getValue(year)
            val film = films[year]
            if (film != null && all.size >= 2) {
                val chosen = listOfNotNull(
                    peakMonth(all), longest(all),
                    // In the first recorded year every airport would be "new", which says nothing.
                    if (earlier) newPlaces(all, seen, seenCountries.takeIf { countriesKnown }) else null,
                    topAirport(all), topRoute(all), distance(all),
                ).map { (highlight, legs) ->
                    TravelFilmData(year, legs.map { it.coded }, film.approximateOrder && legs.size > 1, highlight.copy(yearFlights = all.size))
                }
                if (chosen.isNotEmpty()) out[year] = chosen
            }
            for (flight in all) for (point in listOf(flight.coded.from, flight.coded.to)) {
                val code = point.code ?: continue
                seen += code
                point.countryIdentity?.let(seenCountries::add) ?: run { countriesKnown = false }
            }
            if (all.isNotEmpty()) earlier = true
        }
        return out
    }

    /** The film of one flight, or null when there is no line to watch. */
    fun single(year: Int, flight: TravelFilmFlight): TravelFilmData? {
        if (!flight.leg.hasRoute || (flight.leg.distanceKm ?: 0.0) <= 0.0) return null
        return TravelFilmData(year, listOf(flight.coded), highlight = TravelFilmHighlight(TravelFilmHighlightKind.SINGLE_FLIGHT, flight.month, flight.day.takeIf { flight.month != null }))
    }

    private fun List<TravelFilmFlight>.km() = sumOf { it.leg.distanceKm ?: 0.0 }

    /** Most flights; then the longer way, more time, and the earlier month. */
    private fun peakMonth(all: List<TravelFilmFlight>): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        val months = all.filter { it.month != null }.groupBy { it.month!! }
        if (months.size < 2) return null
        val ranked = months.entries.sortedWith(compareByDescending<Map.Entry<Int, List<TravelFilmFlight>>> { it.value.size }
            .thenByDescending { it.value.km() }.thenByDescending { month -> month.value.sumOf { it.minutes ?: 0L } }.thenBy { it.key })
        val (month, flights) = ranked.first()
        // Flights known only by their year could belong to another month and change the result.
        val unknown = all.count { it.month == null }
        if (flights.size < MIN_PEAK_FLIGHTS || (unknown > 0 && ranked[1].value.size + unknown >= flights.size)) return null
        return TravelFilmHighlight(TravelFilmHighlightKind.PEAK_MONTH, month = month) to flights
    }

    private fun longest(all: List<TravelFilmFlight>): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        val measured = all.withIndex().filter { (it.value.leg.distanceKm ?: 0.0) > 0.0 }
        if (measured.map { it.value.leg.distanceKm }.distinct().size < 2) return null
        val best = measured.sortedWith(compareByDescending<IndexedValue<TravelFilmFlight>> { it.value.leg.distanceKm }
            .thenByDescending { it.value.minutes ?: 0L }.thenBy { it.index }).first().value
        // Without a line there is nothing to watch, and the second longest flight is not the longest.
        if (!best.leg.hasRoute) return null
        return TravelFilmHighlight(TravelFilmHighlightKind.LONGEST_FLIGHT, best.month, best.day.takeIf { best.month != null }) to listOf(best)
    }

    /** The flights that first touched an airport. Airports and countries are compared separately with everything before this year. */
    private fun newPlaces(all: List<TravelFilmFlight>, seen: Set<String>, seenCountries: Set<String>?): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        val places = LinkedHashMap<String, TravelFilmPoint>()
        val flights = all.filter { flight ->
            // An airport that the catalogue cannot place would be counted but never shown.
            val fresh = listOf(flight.coded.from, flight.coded.to).filter { it.code != null && it.coordinate != null && it.code !in seen && it.code !in places }
            fresh.forEach { places[it.code!!] = it }
            fresh.isNotEmpty()
        }
        if (places.isEmpty()) return null
        val countries = if (seenCountries == null) null else places.values.filter { it.countryIdentity != null && it.countryIdentity !in seenCountries }
            .distinctBy { it.countryIdentity }.map { TravelFilmPoint(country = it.country, countryKey = it.countryKey, flagEmoji = it.flagEmoji, flagAssetKey = it.flagAssetKey) }
        return TravelFilmHighlight(TravelFilmHighlightKind.NEW_PLACES, places = places.values.toList(), newCountries = countries) to flights
    }

    private fun topAirport(all: List<TravelFilmFlight>): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        val (code, count) = all.flatMap { it.codes.distinct() }.groupingBy { it }.eachCount().entries
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key }).firstOrNull() ?: return null
        if (count < MIN_AIRPORT_FLIGHTS) return null
        val flights = all.filter { code in it.codes }
        if (flights.flatMap { it.codes }.distinct().size - 1 < MIN_AIRPORT_CONNECTIONS) return null
        val hub = flights.first().coded.let { if (it.from.code == code) it.from else it.to }
        if (hub.coordinate == null) return null
        return TravelFilmHighlight(TravelFilmHighlightKind.TOP_AIRPORT, places = listOf(hub)) to flights
    }

    /** Both directions are one route, as in the flight statistics. */
    private fun topRoute(all: List<TravelFilmFlight>): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        val flights = all.filter { it.codes.distinct().size == 2 }.groupBy { it.codes.sorted() }.entries
            .sortedWith(compareByDescending<Map.Entry<List<String>, List<TravelFilmFlight>>> { it.value.size }
                .thenByDescending { it.value.km() }.thenBy { it.key.joinToString("-") }).firstOrNull()?.value ?: return null
        if (flights.size < MIN_ROUTE_FLIGHTS || flights.any { !it.leg.hasRoute }) return null
        val first = flights.first().coded
        return TravelFilmHighlight(TravelFilmHighlightKind.TOP_ROUTE, places = listOf(first.from, first.to)) to flights
    }

    private fun distance(all: List<TravelFilmFlight>): Pair<TravelFilmHighlight, List<TravelFilmFlight>>? {
        // A total that misses a flight is no answer to "how far".
        if (all.size < MIN_DISTANCE_FLIGHTS || all.any { it.leg.distanceKm == null } || all.km() < MIN_DISTANCE_KM) return null
        return TravelFilmHighlight(TravelFilmHighlightKind.DISTANCE) to all
    }
}
