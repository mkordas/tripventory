package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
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
        response.exceptionOrNull()?.let { if (!isRetryableForOfflineRead(it)) throw it }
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

internal fun entityReadScope(id: String): String = "entity:$id"
internal fun airportProfileReadScope(id: String): String = "airport-profile:$id"
internal fun connectionsReadScope(id: String): String = "airport-connections:$id"

internal fun isAuthoritativeDenial(error: Throwable?): Boolean =
    (error as? ApiCallException)?.statusCode.let { it == 401 || it == 403 }

internal fun isRetryableForOfflineRead(error: Throwable): Boolean = when (error) {
    is ApiCallException -> error.statusCode == 408 || error.statusCode == 429 || error.statusCode >= 500
    is kotlinx.io.IOException -> true
    is io.ktor.client.plugins.HttpRequestTimeoutException -> true
    else -> false
}

internal val privateAirportHistoryKeys = listOf(
    io.tripventory.shared.offline.OfflineReadCache.KEY_FLIGHTS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_DATE_ONLY_FLIGHTS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_VISITS,
    io.tripventory.shared.offline.OfflineReadCache.KEY_VISIT_TIMELINE,
)

internal data class AirportPassportLookup(val loading: Boolean = false, val data: AirportPassportData? = null)

@Composable
internal fun rememberAirportPassport(id: String?, collector: AirportCollectorSources?): AirportPassportLookup {
    val revision = collector?.catalogue?.revision?.collectAsState()?.value
    val denials = collector?.readCache?.privateReadDenials?.collectAsState()?.value.orEmpty()
    val allowed = id != null && entityReadScope(id) !in denials && airportProfileReadScope(id) !in denials && privateAirportHistoryKeys.none { it in denials }
    var lookup by remember(id, collector, revision, allowed) {
        mutableStateOf(AirportPassportLookup(loading = allowed && collector != null))
    }
    LaunchedEffect(id, collector, revision, allowed) {
        if (collector == null || id == null || !allowed) return@LaunchedEffect
        val copy = collector.catalogue.catalogueCopy()
        val airports = copy.airports
        currentCoroutineContext().ensureActive()
        val entry = airports.firstOrNull { it.geoEntityId == id }
        if (entry == null) {
            lookup = AirportPassportLookup()
            return@LaunchedEffect
        }
        val facts = airportPassportFacts(entry.iataCode, collector.flights, collector.historyComplete)
        val crown = io.tripventory.shared.offline.airports.AirportWorldSets.resolveCrownJewels(
            airports, loadAirportCrownJewels().mapTo(mutableSetOf()) { it.iata },
        ).member(entry.iataCode, entry.geoEntityId)?.iataCode
        if (collector.catalogue.revision.value != revision) return@LaunchedEffect
        lookup = AirportPassportLookup(data = AirportPassportData(entry, facts, publishedScoresAvailable = copy.publishedScoresAvailable, crownJewelIata = crown))
        val counters = loadAirportCounters(airports, collector.readCache, collector.outbox)[id]
        currentCoroutineContext().ensureActive()
        if (collector.catalogue.revision.value != revision) return@LaunchedEffect
        lookup = AirportPassportLookup(data = AirportPassportData(entry, facts.copy(counters = counters), publishedScoresAvailable = copy.publishedScoresAvailable, crownJewelIata = crown))
    }
    return if (allowed && collector?.catalogue?.revision?.value == revision) lookup else AirportPassportLookup()
}

@Composable
internal fun OfflineAirportPassport(data: AirportPassportData) {
    val strings = LocalUiStrings.current
    var crownJewelReason by remember(data.airport.geoEntityId, data.crownJewelIata, strings.language.code) { mutableStateOf<String?>(null) }
    LaunchedEffect(data.airport.geoEntityId, data.crownJewelIata, strings.language.code) {
        val iata = data.crownJewelIata ?: return@LaunchedEffect
        val reason = loadAirportCrownJewelReason(iata, strings.language.code)
        currentCoroutineContext().ensureActive()
        crownJewelReason = reason
    }
    val profile = data.airport.directoryItem().localProfile(data.airport)
    AirportPassport(
        profile = profile, data = data, onOpenFlights = null, connections = {}, boardContent = {},
        crownJewelReason = crownJewelReason,
        extraDetails = { AirportPassengerStatisticsCard(profile) {} }
    )
}
