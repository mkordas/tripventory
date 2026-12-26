package io.tripventory.compose.wrapped

import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.domain.wrapped.WrappedSpan
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.serialization.builtins.ListSerializer

internal fun FlightActivityDto.inWrapped() = status == "COMPLETED" || status == "DIVERTED"
internal fun RoadTripDto.inWrapped() = status == "COMPLETED"
internal fun VisitTimelineEntryDto.inWrapped() =
    eventType == "VISIT" && entityType == "ATTRACTION" && source != "DERIVED_PROPAGATION"

// Match the footprint's local dates independently for each endpoint, including partial corrections.
internal fun FlightActivityDto.journeySpan() = flightSpan(
    (actualDeparture ?: flight.scheduledDeparture).localDateTime,
    (actualArrival ?: flight.scheduledArrival).localDateTime,
)
internal fun RoadTripDto.journeySpan() = WrappedSpan.of(startsOn, endsOn)
internal fun VisitTimelineEntryDto.journeySpan() = visitSpan(precision, startsOn, endsOn)

/** Use the studio's cached sources. A logbook date alone is not evidence that a slide can be built. */
internal fun OfflineReadCache.journeyActivities(): Map<String, WrappedSpan> = buildMap {
    load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty().forEach { item ->
        if (item.inWrapped()) item.journeySpan()?.let { put(item.id, it) }
    }
    load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer())).orEmpty().forEach { item ->
        if (item.inWrapped()) item.journeySpan()?.let { put(item.activityId, it) }
    }
    load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())).orEmpty().forEach { item ->
        if (item.inWrapped()) item.journeySpan()?.let { put(item.activityId, it) }
    }
}
