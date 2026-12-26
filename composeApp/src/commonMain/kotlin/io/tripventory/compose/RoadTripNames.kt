package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDistanceMethodology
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
    val from = trip.startsOn ?: trip.startedAt?.substringBefore('T')?.takeIf { it.length == 10 }
    val to = trip.endsOn
    return when {
        from == null && to == null -> ""
        from == null -> "${strings.text(UiTextWorld.ROAD_DATE_TO)} ${strings.date(to!!)}" // only the end is known
        to == null -> if (trip.startsOn != null && trip.captureMode != "GPS_RECORDING") "${strings.text(UiTextWorld.ROAD_DATE_FROM)} ${strings.date(from)}" else strings.date(from)
        from == to -> strings.date(from)
        else -> "${strings.date(from)} – ${strings.date(to)}"
    }
}

/** Trips of one calendar year (newest first); `year` is null for the trips without any date. */
internal data class TripYearGroup(val year: String?, val trips: List<RoadTripDto>, val showHeading: Boolean = true) {
    val totalKm: Double? get() = trips.measuredTripDistanceKm()
    val partialDistance: Boolean get() = trips.any { it.hasIncompleteDistance() }
}

private fun tripDay(trip: RoadTripDto): String = trip.startsOn ?: trip.endsOn ?: trip.startedAt?.substringBefore('T') ?: ""

enum class TripSort { ADDED, TRIP_DATE }

/** The saved list: by default newest-added first in one list; by trip date it is grouped by year (see [groupTripsByYear]). */
internal fun groupTrips(trips: List<RoadTripDto>, sort: TripSort): List<TripYearGroup> = when (sort) {
    TripSort.TRIP_DATE -> groupTripsByYear(trips)
    TripSort.ADDED -> listOf(TripYearGroup(null, trips.sortedByDescending { it.createdAt }, showHeading = false))
}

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
    if (trip.countriesVisited.isNotEmpty()) lines += (trip.countryFlags.filter { !it.startsWith("asset:") } + trip.countriesVisited.joinToString()).joinToString(" ")
    trip.distanceKm?.let { lines += "${strings.decimal(it)} km · ${localizedTripDistance(strings, trip.captureMode)}" }
    if (trip.cityStops.isNotEmpty()) {
        lines += ""
        trip.cityStops.forEachIndexed { index, stop -> lines += "${index + 1}. ${stop.cityName}" + (stop.countryNames.firstOrNull()?.let { " ($it)" } ?: "") }
    }
    lines += ""
    lines += "Tripventory"
    return lines.joinToString("\n")
}

/** Every country of the trip once, in route order, with whether this trip reached it for the first time. */
internal fun tripCountryEntries(trip: RoadTripDto): List<Pair<String, Boolean>> {
    val countries = trip.countriesVisited.toSet()
    val onRoute = trip.cityStops.flatMap { it.countryNames }.toSet()
    val visitedOnRoute = trip.cityStops.filterNot { it.transit }.flatMap { it.countryNames }.toSet()
    val firstTime = trip.firstTimeCountries.toSet()
    return (trip.cityStops.flatMap { it.countryNames }.filter { it in countries } + trip.countriesVisited)
        .distinct().map { name -> name to (name in firstTime && (name !in onRoute || name in visitedOnRoute)) }
}

internal fun RoadTripDto.hasPartialDistance(): Boolean =
    distanceMethodology == RoadTripDistanceMethodology.PARTIAL_HAVERSINE

internal fun RoadTripDto.hasIncompleteDistance(): Boolean = distanceKm == null || hasPartialDistance()

internal fun List<RoadTripDto>.measuredTripDistanceKm(): Double? =
    mapNotNull { it.distanceKm }.takeIf { it.isNotEmpty() }?.sum()

internal fun roadTripDistanceLabel(km: Double, partial: Boolean, strings: UiStrings, decimals: Int = 1): String {
    val distance = strings.decimal(km, decimals)
    return if (partial) strings.text(UiTextWorld.DISTANCE_PARTIAL_LABEL, distance) else "$distance km"
}
