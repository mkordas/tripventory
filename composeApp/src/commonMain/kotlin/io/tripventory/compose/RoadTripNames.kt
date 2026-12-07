package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.TravelMode

/**
 * The name shown for a trip. A name the user typed wins; otherwise it is calculated from the stops in the reader's
 * language ("Paris → Frankfurt"), and an unnamed GPS recording becomes "<mode> · <date>".
 */
internal fun roadTripDisplayName(trip: RoadTripDto, strings: UiStrings): String {
    if (trip.customTitle && trip.title.isNotBlank()) return trip.title
    val route = routeName(trip.cityStops.map { it.cityName })
    if (route.isNotBlank()) return route
    val mode = localizedTravelMode(strings, TravelMode.fromApi(trip.travelMode))
    val day = (trip.startedAt ?: trip.createdAt).substringBefore('T')
    return if (day.length == 10) "$mode · ${strings.date(day)}" else mode
}

/** Single date for a one-day trip, `from – to` otherwise, empty for an undated one. */
internal fun roadTripDateLabel(trip: RoadTripDto, strings: UiStrings): String {
    val from = trip.startsOn ?: trip.startedAt?.substringBefore('T')?.takeIf { it.length == 10 } ?: return ""
    val to = trip.endsOn ?: from
    return if (from == to) strings.date(from) else "${strings.date(from)} – ${strings.date(to)}"
}

/** Trips of one calendar year (newest first); `year` is null for the trips without any date. */
internal data class TripYearGroup(val year: String?, val trips: List<RoadTripDto>) {
    val totalKm: Double get() = trips.sumOf { it.distanceKm ?: 0.0 }
}

private fun tripDay(trip: RoadTripDto): String = trip.startsOn ?: trip.startedAt?.substringBefore('T') ?: ""

/** Newest trip first, grouped by year; undated trips come last as their own group. */
internal fun groupTripsByYear(trips: List<RoadTripDto>): List<TripYearGroup> {
    val sorted = trips.sortedWith(compareByDescending<RoadTripDto> { tripDay(it) }.thenByDescending { it.createdAt })
    return sorted.groupBy { tripDay(it).take(4).takeIf { year -> year.length == 4 } }
        .map { (year, items) -> TripYearGroup(year, items) }
}

/** "Paris → Frankfurt"; a longer route keeps its ends and counts the rest ("Paris → Nice +3"), the full route is shown elsewhere. */
internal fun routeName(places: List<String>): String = when {
    places.size <= 2 -> places.joinToString(" → ")
    else -> "${places.first()} → ${places.last()} +${places.size - 2}"
}

/** Countries a trip reached for the first time among the saved trips (transit stops never count). Trips without any date come last. */
internal fun firstTimeCountries(trips: List<RoadTripDto>): Map<String, List<String>> {
    fun countriesOf(trip: RoadTripDto) = trip.cityStops.filter { !it.transit }.flatMap { it.countryNames }.distinct()
    // An undated trip sorts after every dated one, so it is "first" only for a country no dated trip reached.
    val ordered = trips.sortedWith(compareBy<RoadTripDto> { tripDay(it).ifEmpty { "9999-99-99" } }.thenBy { it.createdAt })
    val seen = mutableSetOf<String>()
    val result = mutableMapOf<String, List<String>>()
    ordered.forEach { trip ->
        val fresh = countriesOf(trip).filter { seen.add(it) }
        if (fresh.isNotEmpty()) result[trip.id] = fresh
    }
    return result
}

internal data class TripHighlights(
    val longest: RoadTripDto?,
    val favouriteMode: TravelMode?,
    val favouriteModeTrips: Int,
    val bestYear: String?,
    val bestYearCountries: Int
)

/** Longest trip by known distance, the mode used most often and the year with the most countries (transit stops excluded). */
internal fun tripHighlights(trips: List<RoadTripDto>): TripHighlights {
    val longest = trips.filter { (it.distanceKm ?: 0.0) > 0.0 }.maxByOrNull { it.distanceKm ?: 0.0 }
    val modeCounts = trips.groupingBy { TravelMode.fromApi(it.travelMode) }.eachCount()
    val favourite = modeCounts.maxWithOrNull(compareBy<Map.Entry<TravelMode, Int>> { it.value }.thenBy { -it.key.ordinal })
    val perYear = trips.filter { tripDay(it).length >= 4 }.groupBy { tripDay(it).take(4) }
        .mapValues { (_, items) -> items.flatMap { t -> t.cityStops.filter { !it.transit }.flatMap { it.countryNames } }.distinct().size }
    val best = perYear.filter { it.value > 0 }.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
    return TripHighlights(longest, favourite?.key, favourite?.value ?: 0, best?.key, best?.value ?: 0)
}

/** Plain-text summary for sharing: name, mode and dates, countries with flags, distance and the places in order. */
internal fun roadTripSummary(trip: RoadTripDto, strings: UiStrings): String {
    val mode = TravelMode.fromApi(trip.travelMode)
    val lines = mutableListOf<String>()
    lines += roadTripDisplayName(trip, strings)
    lines += listOf(localizedTravelMode(strings, mode), roadTripDateLabel(trip, strings)).filter { it.isNotBlank() }.joinToString(" · ")
    if (trip.countriesVisited.isNotEmpty()) lines += (trip.countryFlags + trip.countriesVisited.joinToString()).joinToString(" ")
    trip.distanceKm?.let { lines += "${strings.decimal(it)} km · ${localizedTripDistance(strings, trip.captureMode)}" }
    if (trip.cityStops.isNotEmpty()) {
        lines += ""
        trip.cityStops.forEachIndexed { index, stop -> lines += "${index + 1}. ${stop.cityName}" + (stop.countryNames.firstOrNull()?.let { " ($it)" } ?: "") }
    }
    lines += ""
    lines += "Tripventory"
    return lines.joinToString("\n")
}
