package io.tripventory.compose

import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.domain.TravelMode

/**
 * The name shown for a trip. A name the user typed wins; otherwise it is calculated from the stops in the reader's
 * language ("Paris → Frankfurt"), and an unnamed GPS recording becomes "<mode> · <date>".
 */
internal fun roadTripDisplayName(trip: RoadTripDto, strings: UiStrings): String {
    if (trip.customTitle && trip.title.isNotBlank()) return trip.title
    val route = trip.cityStops.joinToString(" → ") { it.cityName }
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
