package io.tripventory.compose.explore

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightHistoryAvailability
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.applyAirportCorrections
import io.tripventory.compose.projectableAirportMutations
import io.tripventory.compose.queuedManualFlights
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.domain.GeoCoordinate
import io.tripventory.shared.domain.SavedFlightOption
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.FlyoverEstimate
import io.tripventory.shared.explore.FlyoverStats
import io.tripventory.shared.flight.FlightRouteInput
import io.tripventory.shared.flight.FlightYear
import io.tripventory.shared.offline.PendingMutation
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.FlightEndpoints
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Same account-scoped snapshot as Flights. Do not retain route inputs in the ledger or export model. */
internal class LedgerFlights(
    private val saved: List<SavedFlightOption>,
    private val pending: List<PendingMutation>,
    val availability: FlightHistoryAvailability,
    private val inFlightCorrections: Set<String> = emptySet(),
) {
    /** Same access-gated history as the ledger. An unresolved deletion or correction must not
     * resurrect an obsolete planned route out of the offline flight packs. */
    fun handoffCandidates(): List<SavedFlightOption> {
        val blocked = mutableSetOf<String>()
        for (mutation in pending) {
            val key = when (mutation.mutationType) {
                "ACTIVITY_SOFT_DELETE" -> "activitySoftDelete"
                "ACTIVITY_RESTORE" -> "activityRestore"
                else -> continue
            }
            val id = runCatching {
                Json.parseToJsonElement(mutation.payloadJson).jsonObject[key]?.jsonObject
                    ?.get("activityId")?.jsonPrimitive?.content
            }.getOrNull() ?: return emptyList()
            blocked.add(id)
        }
        return saved.filter { !it.dateOnly && it.id !in blocked && it.id !in inFlightCorrections &&
            !io.tripventory.compose.hasPendingBriefingCorrection(pending, it.id) }
    }

    fun knownDealAirports(): Set<String>? {
        if (!availability.hasKnownTotal || inFlightCorrections.isNotEmpty()) return null
        return routes().flatMap { flight ->
            when (flight.status) {
                "COMPLETED" -> listOf(flight.originIata, flight.destinationIata)
                "DIVERTED" -> listOfNotNull(flight.originIata, flight.actualDestinationIata)
                else -> emptyList()
            }
        }.filter { it.length == 3 }.toSet().ifEmpty { null }
    }

    private fun routes(): List<FlightRouteInput> {
        val active = projectableAirportMutations(pending)
        val removed = mutableSetOf<String>()
        for (mutation in active) {
            val key = when (mutation.mutationType) {
                "ACTIVITY_SOFT_DELETE" -> "activitySoftDelete"
                "ACTIVITY_RESTORE" -> "activityRestore"
                else -> continue
            }
            val id = runCatching {
                Json.parseToJsonElement(mutation.payloadJson).jsonObject[key]?.jsonObject
                    ?.get("activityId")?.jsonPrimitive?.content
            }.getOrNull() ?: continue
            if (key == "activitySoftDelete") removed.add(id) else removed.remove(id)
        }

        val endpoints = mutableMapOf<String, FlightEndpoints>()
        val years = mutableMapOf<String, Int?>()
        val versions = mutableMapOf<String, Long>()
        for (flight in saved) {
            if (flight.id in removed || (flight.dateOnly && flight.id in endpoints)) continue
            endpoints[flight.id] = FlightEndpoints(
                flight.status, flight.originIata.orEmpty(), flight.destinationIata.orEmpty(), flight.actualDestinationIata,
            )
            val departure = flight.actualDepartureLocal ?: flight.scheduledDepartureLocal ?: flight.departureSpanStart
            years[flight.id] = departure?.let(FlightYear::ofLocal)
            if (!flight.dateOnly) versions[flight.id] = flight.rowVersion
        }
        applyAirportCorrections(active, endpoints, versions) { id, local -> years[id] = FlightYear.ofLocal(local) }
        return endpoints.map { (id, f) ->
            FlightRouteInput(f.status, f.originIata, f.destinationIata, f.actualDestinationIata, years[id])
        } + queuedManualFlights(active).map { f ->
            val departure = f.departure?.localDateTime ?: f.departureSpanStart
            FlightRouteInput(f.status, f.originIata, f.destinationIata, departureYear = departure?.let(FlightYear::ofLocal))
        }
    }

    suspend fun estimate(index: ExploreIndex, airports: List<AirportSnapshotEntryDto>, year: Int?): FlyoverEstimate {
        if (!availability.hasKnownTotal) return FlyoverEstimate(null, true)
        val routes = routes()
        val codes = routes.flatMapTo(mutableSetOf()) {
            listOf(it.originIata, it.actualDestinationIata ?: it.destinationIata).map { code -> code.trim().uppercase() }
        }
        // An IATA code can be reassigned. Without an airport ID, leave an ambiguous endpoint unknown.
        val coordinates = mutableMapOf<String, GeoCoordinate?>()
        for (airport in airports) {
            val code = airport.iataCode.trim().uppercase()
            if (code in codes) {
                coordinates[code] = if (code in coordinates) null else GeoCoordinate.fromNullable(airport.latitude, airport.longitude)
            }
        }
        return FlyoverStats.estimate(index, routes, year) { coordinates[it] }
    }
}

@Composable
internal fun LedgerFlyover(
    index: ExploreIndex,
    airports: AirportOfflineCatalogue,
    flights: LedgerFlights,
    year: Int?,
    airportCatalogueRefreshPending: Boolean,
) {
    val revision by airports.revision.collectAsState()
    var result by remember(index, airports, revision, flights, year) { mutableStateOf<FlyoverEstimate?>(null) }
    LaunchedEffect(index, airports, revision, flights, year, airportCatalogueRefreshPending) {
        result = withContext(Dispatchers.Default) {
            val entries = airports.all()
            // An empty cold-start cache is not evidence that the logged route is unplottable.
            // Keep the existing loading state while the singleton catalogue refresh is pending.
            if (entries.isEmpty() && airportCatalogueRefreshPending) null
            else flights.estimate(index, entries, year)
        }
    }
    FlyoverCard(result, flights.availability == FlightHistoryAvailability.CACHED)
}

@Composable
internal fun FlyoverCard(result: FlyoverEstimate?, cached: Boolean) {
    val strings = LocalUiStrings.current
    val count = result?.places
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().testTag("explore-ledger-flyover"),
        shape = MaterialTheme.shapes.large,
        color = colors.primary.copy(alpha = 0.09f),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.Top,
            ) {
                Icon(TripventoryIcons.Flight, null, Modifier.size(22.dp), tint = colors.primary)
                // A weighted, full-width text column avoids fractional intrinsic widths
                // and allows both number and label to wrap at large font scales.
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (count != null) {
                        Text(
                            strings.integer(count.toLong()),
                            modifier = Modifier.fillMaxWidth().testTag("explore-ledger-flyover-count"),
                            style = MaterialTheme.typography.headlineSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = colors.primary,
                        )
                    }
                    Text(
                        strings.text(UiTextWorld.EXPLORE_LEDGER_FLYOVER),
                        modifier = Modifier.fillMaxWidth().testTag("explore-ledger-flyover-title"),
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                    )
                }
            }
            val note = when {
                result == null -> strings.text(UiText.STATE_LOADING)
                count == null -> strings.text(UiTextWorld.EXPLORE_LEDGER_FLYOVER_UNKNOWN)
                else -> strings.text(UiTextWorld.EXPLORE_LEDGER_FLYOVER_DETAIL, FlyoverStats.HALF_WIDTH_KM.toString())
            }
            Text(note, Modifier.fillMaxWidth().testTag("explore-ledger-flyover-note"), style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            if (count != null && result?.incomplete == true) {
                Text(strings.text(UiTextWorld.EXPLORE_LEDGER_FLYOVER_PARTIAL), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
            }
            if (count != null && cached) {
                Text(strings.text(UiTextWorld.EXPLORE_LEDGER_FLYOVER_CACHED), Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
