package io.tripventory.compose.timeline

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.LogbookEntryDto
import io.tripventory.shared.api.LogbookEraDto
import io.tripventory.shared.api.LogbookPageDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.io.IOException
import io.ktor.client.plugins.HttpRequestTimeoutException
import kotlinx.serialization.builtins.ListSerializer

/**
 * The logbook rebuilt from the last-synced flights, trips and visits, as one page. Only copies the cache still
 * authorizes are read, so no second private copy is kept. Null when nothing was ever saved.
 */
internal const val LOGBOOK_READ_SCOPE = "logbook-read"
internal val LOGBOOK_COPY_SOURCES = listOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    OfflineReadCache.KEY_ROAD_TRIPS, OfflineReadCache.KEY_VISIT_TIMELINE)

internal fun logbookCopyTransportFailure(failure: Throwable): Boolean =
    failure is IOException || failure is HttpRequestTimeoutException

internal fun LogbookState.currentFor(cache: OfflineReadCache): Boolean {
    if (cache.privateReadDenied(LOGBOOK_READ_SCOPE)) return false
    val stamp = readStamp ?: return entries.isEmpty() && eras.isEmpty()
    val current = cache.privateReadRevocations.value
    return stamp.currentFor(current, LOGBOOK_READ_SCOPE) &&
        (!fromCopy || LOGBOOK_COPY_SOURCES.all { stamp.currentFor(current, it) })
}

internal fun offlineLogbook(cache: OfflineReadCache, year: Int?): LogbookPageDto? {
    if (cache.privateReadDenied(LOGBOOK_READ_SCOPE)) return null
    val flights = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val dateOnly = cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
    val trips = cache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
    val visits = cache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer()))
    if (flights == null && dateOnly == null && trips == null && visits == null) return null
    val entries = buildList {
        for (flight in flights.orEmpty().filterNot { it.status in HIDDEN }) {
            val departure = (flight.actualDeparture ?: flight.flight.scheduledDeparture).localDateTime.take(10)
            val destination = flight.actualDestinationIata ?: flight.flight.destinationIata
            add(LogbookEntryDto(flight.id, "FLIGHT", departure, title = "${flight.flight.originIata} → $destination",
                subtitle = flight.flight.flightNumber, targetId = flight.id))
        }
        for (flight in dateOnly.orEmpty().filterNot { it.status in HIDDEN }) {
            val destination = flight.actualDestinationIata ?: flight.destinationIata
            add(LogbookEntryDto(flight.id, "FLIGHT", flight.departureDate ?: flight.departureSpanStart,
                title = "${flight.originIata} → $destination", subtitle = flight.flightNumber, targetId = flight.id,
                datePrecision = flight.timePrecision))
        }
        for (trip in trips.orEmpty().filterNot { it.status in HIDDEN }) {
            add(LogbookEntryDto(trip.activityId, "TRIP", trip.startsOn, trip.endsOn, trip.title, targetId = trip.id))
        }
        for (visit in visits.orEmpty().filter { it.eventType == "VISIT" && it.source != "DERIVED_PROPAGATION" }) {
            add(LogbookEntryDto(visit.activityId, "VISIT", visit.startsOn, visit.endsOn, visit.placeName,
                geoEntityId = visit.geoEntityId, datePrecision = visit.precision))
        }
    }.distinctBy { it.activityId }
        .sortedWith(compareByDescending<LogbookEntryDto> { it.occurredOn.orEmpty() }.thenByDescending { it.activityId })
    var total = 0
    val eras = entries.mapNotNull { it.year() }.groupingBy { it }.eachCount().entries.sortedBy { it.key }
        .map { (each, items) -> total += items; LogbookEraDto(each, items, total) }
    return LogbookPageDto(entries.filter { year == null || it.year() == year }, eras = eras)
}

private val HIDDEN = setOf("CANCELLED", "SOFT_DELETED", "DELETED")

private fun LogbookEntryDto.year(): Int? = occurredOn?.take(4)?.toIntOrNull()
