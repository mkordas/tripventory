package io.tripventory.compose

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.tripventory.compose.map.FlightRouteMapPanel
import io.tripventory.shared.api.DateOnlyFlightDto
import io.tripventory.shared.api.FlightActivityDto
import io.tripventory.shared.api.ManualFlightDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.flight.FleetEntry
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightRouteMap
import io.tripventory.shared.flight.FlightRouteMapBuilder
import io.tripventory.shared.flight.FlightYear
import io.tripventory.shared.offline.OfflineOutbox
import io.tripventory.shared.offline.OfflineReadCache
import io.tripventory.shared.offline.PrivateReadRevocations
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

internal val privateFlightProjectionKeys = listOf(OfflineReadCache.KEY_FLIGHTS, OfflineReadCache.KEY_DATE_ONLY_FLIGHTS)

/** A previously computed private projection cannot survive revocation or account replacement. */
internal data class PrivateHistoryProjection<T>(
    val owner: OfflineReadCache,
    val stamp: PrivateReadRevocations,
    val value: T,
) {
    fun visible(cache: OfflineReadCache, scopes: List<String>): T? {
        val latest = cache.privateReadRevocations.value
        return value.takeIf {
            owner === cache && scopes.all { scope ->
                !cache.privateReadDenied(scope) && stamp.currentFor(latest, scope)
            }
        }
    }
}

internal data class PrivateHistoryFrame(val denied: Boolean, val key: List<Any?>)

@Composable
internal fun privateHistoryFrame(cache: OfflineReadCache, scopes: List<String>): PrivateHistoryFrame {
    val observedDenials by cache.privateReadDenials.collectAsState()
    val observedRevocations by cache.privateReadRevocations.collectAsState()
    val currentDenials = cache.privateReadDenials.value.let { if (it == observedDenials) observedDenials else it }
    val current = cache.privateReadRevocations.value.let { if (it == observedRevocations) observedRevocations else it }
    return PrivateHistoryFrame(scopes.any { it in currentDenials },
        listOf(current.accountEpoch, scopes.map { current.scopes[it] }))
}

/**
 * Every flight of the user as route lines, from cached flights, flights queued offline and the on-device airport copy.
 * Null until the first computation finishes. [refreshKey] recomputes it when the pending queue changes.
 */
@Composable
internal fun rememberFlightRouteMap(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    refreshKey: Any? = null,
    /** Draws only the flights that departed in this calendar year; null draws every year. */
    year: Int? = null,
    /** Draws only the flights that departed in this year or earlier (Overview Era scrubber); null draws every year. */
    throughYear: Int? = null,
    /** Draws only the flights wholly inside these local days (Overview month or custom range). */
    within: ClosedRange<kotlinx.datetime.LocalDate>? = null,
): FlightRouteMap? {
    val revision by catalogue.revision.collectAsState()
    // Reuse the catalogue and parsed log while scrubbing. A catalogue refresh can finish after first paint.
    val privateFrame = privateHistoryFrame(readCache, privateFlightProjectionKeys)
    var projection by remember(catalogue, readCache, outbox) {
        mutableStateOf<PrivateHistoryProjection<(Int?, Int?, ClosedRange<kotlinx.datetime.LocalDate>?) -> FlightRouteMap>?>(null)
    }
    LaunchedEffect(catalogue, revision, readCache, outbox, refreshKey, privateFrame.key, privateFrame.denied) {
        if (privateFrame.denied || privateFlightProjectionKeys.any(readCache::privateReadDenied)) {
            projection = null
            return@LaunchedEffect
        }
        val stamp = readCache.privateReadRevocations.value
        // One entry per IATA code; an active airport wins over a closed one that used the same code.
        val byIata = catalogue.all()
            .filter { it.iataCode.isNotBlank() }
            .groupBy { it.iataCode.trim().uppercase() }
            .mapValues { (_, entries) -> entries.firstOrNull { it.lifecycleStatus != "CLOSED" } ?: entries.first() }
        val labels = byIata.mapValues { (_, a) -> a.name }
        val coordinates = byIata.mapNotNull { (iata, a) ->
            val lat = a.latitude ?: return@mapNotNull null
            val lon = a.longitude ?: return@mapNotNull null
            runCatching { iata to GeoCoordinate(lat, lon) }.getOrNull()
        }.toMap()
        val synced = readCache.load(OfflineReadCache.KEY_FLIGHTS, ListSerializer(FlightActivityDto.serializer())).orEmpty()
            .map {
                val departure = it.actualDeparture ?: it.flight.scheduledDeparture
                FlightRouteInput(
                    it.status, it.flight.originIata, it.flight.destinationIata, it.actualDestinationIata,
                    FlightYear.ofLocal(departure.localDateTime), airlineDepartureDate(departure.localDateTime), it.flight.routeOperator()
                )
            }
        // Untimed historical flights (TV-277/TV-1141) have no times; their route and year come from their recorded date or span.
        val dateOnly = readCache.load(OfflineReadCache.KEY_DATE_ONLY_FLIGHTS, ListSerializer(DateOnlyFlightDto.serializer())).orEmpty()
            .map {
                val date = it.departureDate ?: it.departureSpanStart
                FlightRouteInput(it.status, it.originIata, it.destinationIata, it.actualDestinationIata,
                    date?.let(FlightYear::ofLocal), airlineDepartureDate(date), airlineBrandCode(it.carrierCode, it.flightNumber.orEmpty()),
                    airlineDepartureDate(it.departureSpanEnd))
            }
        val queued = outbox.pending().filter { it.mutationType == "FLIGHT_MANUAL_CREATE" }
            .mapNotNull { runCatching { Json.decodeFromString<ManualFlightOfflinePayload>(it.payloadJson).manualFlight }.getOrNull() }
            .map { f: ManualFlightDto ->
                val date = f.departure?.localDateTime ?: f.departureSpanStart
                FlightRouteInput(f.status, f.originIata, f.destinationIata, null,
                    date?.let(FlightYear::ofLocal), airlineDepartureDate(date), airlineBrandCode(f.carrierCode, f.flightNumber.orEmpty()),
                    airlineDepartureDate(f.departureSpanEnd))
            }
        val airspace = RouteAirspace.load()
        val inputs = synced + dateOnly + queued
        currentCoroutineContext().ensureActive()
        val built: (Int?, Int?, ClosedRange<kotlinx.datetime.LocalDate>?) -> FlightRouteMap = { single, through, days ->
            FlightRouteMapBuilder.build(
                inputs, airspace = airspace, labelOf = { labels[it] }, year = single,
                throughYear = through, airspaceUnavailable = airspace == null, departureWithin = days
            ) { coordinates[it] }
        }
        val next = PrivateHistoryProjection(readCache, stamp, built)
        if (next.visible(readCache, privateFlightProjectionKeys) != null) projection = next
    }
    val build = projection?.visible(readCache, privateFlightProjectionKeys)
    return remember(build, year, throughYear, within) { build?.invoke(year, throughYear, within) }
}

/** Completion is independent of payload availability, and belongs to the exact current input. */
internal data class AirportInsightsLane<T>(val value: T?, val settled: Boolean)
internal data class AirportInsightsData(val rarest: AirportInsightsLane<RarestVisitedAirportData>, val fleet: AirportInsightsLane<List<FleetEntry>>) {
    val settled: Boolean get() = rarest.settled && fleet.settled

    /** A previous settled (including denied) projection is not a current authorized shelf. */
    fun currentFleetReady(historyReady: Boolean, pairAllowed: Boolean, airportHistoryDenied: Boolean): Boolean =
        historyReady && pairAllowed && !airportHistoryDenied && settled && fleet.value != null
}

/** Route-owned data does not disappear when an adjacent lazy item leaves the viewport. */
@Composable
internal fun rememberAirportInsightsData(
    catalogue: AirportOfflineCatalogue, readCache: OfflineReadCache, outbox: OfflineOutbox,
    refreshKey: Any?, aircraftTypeApi: AircraftTypeApi?, active: Boolean,
): AirportInsightsData = AirportInsightsData(
    rememberRarestVisitedAirports(catalogue, readCache, outbox, refreshKey, active),
    rememberPersonalFleet(readCache, aircraftTypeApi, refreshKey, active),
)

/** Overview: a flights-only map kept behind a toggle (the main map lives on the Overview). */
@Composable
internal fun AirportInsights(
    catalogue: AirportOfflineCatalogue,
    readCache: OfflineReadCache,
    outbox: OfflineOutbox,
    strings: UiStrings,
    refreshKey: Any? = null,
    data: AirportInsightsData,
) {
    val privateFrame = privateHistoryFrame(readCache, privateAirportHistoryKeys)
    if (privateFrame.denied) return
    // A rapid deny/regrant may be coalesced by Compose. The revision key still
    // retires every remembered private shelf before rebuilding from its cache.
    key(readCache, privateFrame.key) {
        var showRoutes by remember { mutableStateOf(false) }
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            AirportDisclosure(
                strings.text(if (showRoutes) UiTextAviation.FM_HIDE else UiTextAviation.FM_SHOW),
                "flight-routes-toggle", showRoutes, TripventoryIcons.Route,
                shape = MaterialTheme.shapes.medium, textColor = MaterialTheme.colorScheme.primary,
                chevronTint = MaterialTheme.colorScheme.primary
            ) { showRoutes = it }
            if (showRoutes) {
                val routes = rememberFlightRouteMap(catalogue, readCache, outbox, refreshKey)
                if (routes == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else FlightRouteMapPanel(routes)
            }
            Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                Column {
                    RarestVisitedAirportsPanel(data.rarest.value, strings)
                    PersonalFleetCard(data.fleet.value, strings)
                }
            }
        }
    }
}
