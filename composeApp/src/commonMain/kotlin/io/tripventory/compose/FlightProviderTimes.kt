package io.tripventory.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.flight.journey.UiTextFlightJourney
import io.tripventory.shared.api.FlightDetailTimesDto
import io.tripventory.shared.domain.SavedFlightOption
import kotlinx.coroutines.CancellationException

/** Supplement the user's record without changing its provenance, timeline or correction editor. */
@Composable
internal fun FlightProviderTimes(
    flight: SavedFlightOption,
    api: FlightApi,
    strings: UiStrings,
    canRead: () -> Boolean,
) {
    if (flight.isCoarseHistorical || flight.flightNumber.isBlank() ||
        flight.status !in setOf("PLANNED", "COMPLETED")) return
    var times by remember(api, flight.id, flight.rowVersion) { mutableStateOf<FlightDetailTimesDto?>(null) }
    LaunchedEffect(api, flight.id, flight.rowVersion) {
        if (!canRead()) return@LaunchedEffect
        val result = try {
            api.refreshDetailTimes(flight.id)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // Offline, older server or unavailable provider. The saved detail stays usable.
            null
        }
        if (canRead()) times = result
    }
    val data = times ?: return
    androidx.compose.runtime.key(api, flight.id, flight.rowVersion) {
        FlightProviderTimePanel(data, strings) {
            if (!canRead()) null else api.flightMedians(flight.id)?.takeIf { canRead() && it.delaysAvailable }?.delays
        }
    }
}

@Composable
internal fun FlightProviderTimePanel(
    data: FlightDetailTimesDto,
    strings: UiStrings,
    loadMedians: suspend () -> List<io.tripventory.shared.api.FlightMedianDto>? = { emptyList() },
) {
    val scheduled = data.scheduledDeparture ?: return
    FlightDetailPanel(modifier = Modifier.testTag("flight-provider-times"), title = "AeroDataBox", icon = TripventoryIcons.Schedule) {
        StationStrip(data, strings)
        Text(strings.text(UiTextAviation.FLIGHT_PROVIDER_LOCAL), modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodySmall)
        ProviderTimeLine(strings.text(UiTextAviation.FLIGHT_DETAIL_SCHEDULED), scheduled, data.scheduledArrival)
        ProviderTimeLine(strings.text(UiTextFlightJourney.SOURCE_ESTIMATED), data.revisedDeparture, data.revisedArrival)
        ProviderTimeLine(strings.text(UiTextAviation.FLIGHT_PROVIDER_RUNWAY), data.runwayDeparture, data.runwayArrival)
        AircraftBriefing(data, strings)
        if (data.delaysAvailable) FlightPunctuality(strings, loadMedians)
    }
}

@Composable
private fun ProviderTimeLine(label: String, departure: String?, arrival: String?) {
    if (departure == null && arrival == null) return
    Column {
        Text(label, modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(providerTimePair(departure, arrival), modifier = Modifier.fillMaxWidth(), style = MaterialTheme.typography.titleSmall)
    }
}

internal fun providerTimePair(departure: String?, arrival: String?): String {
    fun local(value: String?) = value?.take(16)?.replace('T', ' ') ?: "—"
    return "${local(departure)} → ${local(arrival)}"
}
