package io.tripventory.compose.timeline

import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.OnThisDayEchoDto
import io.tripventory.shared.api.OnThisDayEntryDto
import io.tripventory.shared.api.OnThisDayPageDto
import io.tripventory.shared.api.RoadTripDto
import io.tripventory.shared.api.VisitEpisodeDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import io.tripventory.shared.offline.OfflineReadCache
import kotlinx.datetime.LocalDate
import kotlinx.serialization.builtins.ListSerializer

/** Last-synced evidence only. Never infer airport identity from a potentially reassigned IATA code. */
internal fun offlineAnniversaries(cache: OfflineReadCache, today: String): OnThisDayPageDto? {
    val flights = cache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer()))
    val dateOnly = cache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer()))
    val trips = cache.load(OfflineReadCache.KEY_ROAD_TRIPS, ListSerializer(RoadTripDto.serializer()))
    val episodes = cache.load(OfflineReadCache.KEY_VISITS, ListSerializer(VisitEpisodeDto.serializer()))
    val timeline = if (episodes == null) cache.load(OfflineReadCache.KEY_VISIT_TIMELINE, ListSerializer(VisitTimelineEntryDto.serializer())) else null
    if (flights == null && dateOnly == null && trips == null && episodes == null && timeline == null) return null
    val entries = buildList {
        for (flight in flights.orEmpty().filter { historical(it.status) }) {
            val dep = (flight.actualDeparture ?: flight.flight.scheduledDeparture).localDateTime.take(10)
            val destination = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.flight.destinationIata
            add(OnThisDayEntryDto(flight.id, "FLIGHT", dep, 0, "${flight.flight.originIata} → $destination", flight.flight.flightNumber, targetId = flight.id))
        }
        for (flight in dateOnly.orEmpty().filter { historical(it.status) && it.timePrecision == "DATE_ONLY" }) {
            val depDate = flight.departureDate ?: continue
            val dest = flight.actualDestinationIata?.takeIf { flight.status == "DIVERTED" } ?: flight.destinationIata
            add(OnThisDayEntryDto(flight.id, "FLIGHT", depDate, 0, "${flight.originIata} → $dest", flight.flightNumber, targetId = flight.id))
        }
        for (trip in trips.orEmpty().filter { historical(it.status) }) {
            val date = trip.startsOn ?: continue
            add(OnThisDayEntryDto(trip.activityId, "TRIP", date, 0, trip.title, targetId = trip.id, countryFlags = trip.countryFlags))
        }
        for (visit in episodes.orEmpty()) {
            val date = visit.startsOn ?: continue
            if (visit.precision == "EXACT_DAY" && visit.source != "DERIVED_PROPAGATION") {
                add(OnThisDayEntryDto(visit.activityId, "VISIT", date, 0, visit.placeName, geoEntityId = visit.geoEntityId, targetId = visit.geoEntityId))
            }
        }
        for (visit in timeline.orEmpty()) {
            val date = visit.startsOn ?: continue
            if (visit.eventType == "VISIT" && visit.precision == "EXACT_DAY" && visit.source != "DERIVED_PROPAGATION") {
                add(OnThisDayEntryDto(visit.activityId, "VISIT", date, 0, visit.placeName, geoEntityId = visit.geoEntityId, targetId = visit.geoEntityId))
            }
        }
    }
    return localAnniversaryPage(today, entries)
}

private fun historical(status: String) = status !in setOf("PLANNED", "CANCELLED", "SOFT_DELETED", "DELETED")

internal fun localAnniversaryPage(today: String, records: List<OnThisDayEntryDto>): OnThisDayPageDto {
    val now = LocalDate.parse(today)
    val matched = records.mapNotNull { entry ->
        val day = runCatching { LocalDate.parse(entry.occurredOn) }.getOrNull() ?: return@mapNotNull null
        if (day.year >= now.year || day.monthNumber != now.monthNumber || day.dayOfMonth != now.dayOfMonth) null
        else entry.copy(yearsAgo = now.year - day.year, echoes = emptyList(), echoCount = 0)
    }.sortedBy { it.activityId }
        .distinctBy { if (it.kind == "VISIT") Triple(it.kind, it.occurredOn, it.geoEntityId ?: it.activityId) else Triple(it.kind, "", it.activityId) }
        .sortedWith(compareByDescending<OnThisDayEntryDto> { it.occurredOn }.thenByDescending { it.activityId })
    val visits = matched.filter { it.kind == "VISIT" && it.geoEntityId != null }.groupBy { it.geoEntityId }
    val entries = matched.map { entry ->
        val older = if (entry.kind == "VISIT") visits[entry.geoEntityId].orEmpty().filter { it.occurredOn < entry.occurredOn } else emptyList()
        entry.copy(echoCount = older.size, echoes = older.take(12).map {
            OnThisDayEchoDto(it.activityId, it.kind, it.occurredOn, it.yearsAgo, it.title)
        })
    }
    return OnThisDayPageDto(today, entries.take(3), entries)
}
