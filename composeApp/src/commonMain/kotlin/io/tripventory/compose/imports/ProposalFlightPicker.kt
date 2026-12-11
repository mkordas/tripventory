package io.tripventory.compose.imports

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.UiStrings
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.shared.api.FlightCandidateDto
import kotlinx.coroutines.launch

/** The wall-clock part (HH:mm) of a local date-time such as `2027-05-25T09:30`. */
internal fun FlightCandidateDto.departureClock() = scheduledDeparture.localDateTime.substring(11, 16)
internal fun FlightCandidateDto.arrivalClock() = scheduledArrival.localDateTime.substring(11, 16)

/**
 * TV-298: "Show flights that day" for a flight suggestion. Lists the real flights of the chosen route and date from the
 * schedule source; choosing one only fills the suggestion's flight number and local times (nothing is added until the
 * user confirms). Failures and empty results leave the suggestion untouched.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ProposalFlightPicker(
    proposalId: String,
    strings: UiStrings,
    dateReady: Boolean,
    selectedNumber: String,
    /** Changes whenever the route or date changes, so a list of another query is never offered. */
    queryKey: String,
    lookup: suspend (wholeCity: Boolean) -> List<FlightCandidateDto>,
    onPick: (FlightCandidateDto) -> Unit
) {
    val scope = rememberCoroutineScope()
    var busy by remember(proposalId, queryKey) { mutableStateOf(false) }
    var wholeCity by remember(proposalId) { mutableStateOf(false) }
    var flights by remember(proposalId, queryKey) { mutableStateOf<List<FlightCandidateDto>?>(null) }
    var failed by remember(proposalId, queryKey) { mutableStateOf(false) }

    fun load(whole: Boolean) {
        busy = true
        scope.launch {
            runCatching { lookup(whole) }
                .onSuccess { flights = it; failed = false }
                .onFailure { failed = true; flights = null }
            busy = false
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(enabled = dateReady && !busy, onClick = { load(wholeCity) }, modifier = Modifier.testTag("travel-proposal-show-flights")) {
                Text(strings.text(UiTextDiscovery.PROPOSAL_SHOW_FLIGHTS))
            }
            FilterChip(
                enabled = !busy,
                selected = wholeCity,
                onClick = { wholeCity = !wholeCity; if (flights != null && dateReady) load(wholeCity) },
                label = { Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_WHOLE_CITY)) },
                modifier = Modifier.testTag("travel-proposal-flights-whole-city")
            )
        }
        if (!dateReady) Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_NEED_DATE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (failed) Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_FAILED), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("travel-proposal-flights-failed"))
        else if (flights?.isEmpty() == true) Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_NONE), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travel-proposal-flights-none"))
        if (!failed) flights.orEmpty().forEach { flight ->
            Column(Modifier.padding(start = 4.dp).testTag("travel-proposal-flight-${flight.candidateId}")) {
                Text(
                    "${flight.flightNumber} · ${flight.originIata} → ${flight.destinationIata}",
                    style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold
                )
                Text("${flight.departureClock()} → ${flight.arrivalClock()}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(enabled = flight.flightNumber != selectedNumber, onClick = { onPick(flight) }, modifier = Modifier.testTag("travel-proposal-flight-use-${flight.candidateId}")) {
                    Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_USE))
                }
            }
        }
    }
}
