package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.tripventory.shared.api.AirportDirectoryItemDto
import io.tripventory.shared.api.AirportPassengerStatisticsDto
import io.tripventory.shared.api.AirportProfileDto
import io.tripventory.shared.api.AirportSnapshotEntryDto

/** Null means the catalogue is unavailable. An empty list means the search completed. */
internal suspend fun searchAirportDirectory(
    disconnected: Boolean,
    remote: suspend () -> List<AirportDirectoryItemDto>,
    local: suspend () -> List<AirportSnapshotEntryDto>?
): List<AirportDirectoryItemDto>? {
    if (!disconnected) {
        val response = cancellableRunCatching { remote() }
        response.getOrNull()?.let { return it }
        response.exceptionOrNull()?.let { if (!isRetryableForOffline(it)) throw it }
    }
    return local()?.map { it.directoryItem() }
}

internal fun AirportSnapshotEntryDto.directoryItem() = AirportDirectoryItemDto(
    geoEntityId = geoEntityId, iataCode = iataCode, icaoCode = icaoCode, name = name,
    cityName = cityName, countryName = countryName, latitude = latitude, longitude = longitude,
    lifecycleStatus = lifecycleStatus, timeZoneId = timeZoneId
)

internal fun AirportDirectoryItemDto.localProfile(entry: AirportSnapshotEntryDto?): AirportProfileDto {
    // Codes can be reassigned. Never attach another airport's facts by matching IATA alone.
    val snapshot = entry?.takeIf { it.geoEntityId == geoEntityId }
    val passengers = snapshot?.annualPassengers
    val year = snapshot?.passengersYear
    return AirportProfileDto(
        airport = this,
        passengerStatistics = if (passengers != null && year != null) AirportPassengerStatisticsDto(passengers, year) else null
    )
}

internal data class AirportPassportLookup(val loading: Boolean = false, val data: AirportPassportData? = null)

@Composable
internal fun rememberAirportPassport(id: String?, collector: AirportCollectorSources?): AirportPassportLookup {
    val revision = collector?.catalogue?.revision?.collectAsState()?.value
    var lookup by remember(id, collector, revision) {
        mutableStateOf(AirportPassportLookup(loading = id != null && collector != null))
    }
    LaunchedEffect(id, collector, revision) {
        if (collector == null || id == null) return@LaunchedEffect
        val airports = collector.catalogue.all()
        val entry = airports.firstOrNull { it.geoEntityId == id }
        if (entry == null) {
            lookup = AirportPassportLookup()
            return@LaunchedEffect
        }
        val facts = airportPassportFacts(entry.iataCode, collector.flights, collector.historyComplete)
        lookup = AirportPassportLookup(data = AirportPassportData(entry, facts))
        val counters = loadAirportCounters(airports, collector.readCache, collector.outbox)[id]
        lookup = AirportPassportLookup(data = AirportPassportData(entry, facts.copy(counters = counters)))
    }
    return lookup
}

@Composable
internal fun OfflineAirportPassport(data: AirportPassportData) {
    val profile = data.airport.directoryItem().localProfile(data.airport)
    AirportPassport(
        profile = profile, data = data, onOpenFlights = null, connections = {}, boardContent = {},
        extraDetails = { AirportPassengerStatisticsCard(profile) {} }
    )
}
