package io.tripventory.compose.imports

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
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
import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.FlightCandidateDto
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** The wall-clock part (HH:mm) of a local date-time such as `2027-05-25T09:30`. */
internal fun FlightCandidateDto.departureClock() = scheduledDeparture.localDateTime.substring(11, 16)
internal fun FlightCandidateDto.arrivalClock() = scheduledArrival.localDateTime.substring(11, 16)

/** ISO days come from the step picker. Partial clock pairs cannot be confirmed even for past flights. */
internal fun validProposalTimes(required: Boolean, pickedDay: String?, today: String, departure: String, arrival: String): Boolean {
    if (departure.isNotBlank() || arrival.isNotBlank()) return departure.isNotBlank() && arrival.isNotBlank()
    return !required && (pickedDay == null || pickedDay <= today)
}

internal fun List<AirportOptionDto>.hasOtherAirport(selected: String?, country: Boolean): Boolean {
    val airport = firstOrNull { it.id == selected } ?: return false
    return any { it.id != selected && (!country || (airport.cityId != null && it.cityId == airport.cityId)) }
}

/** One route and date. A new query gets fresh state, isolating late responses. */
internal class ProposalFlightMatches {
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var flights by mutableStateOf<List<FlightCandidateDto>?>(null)
        private set

    suspend fun load(lookup: suspend () -> List<FlightCandidateDto>) {
        if (busy) return
        busy = true
        failed = false
        flights = null
        try {
            flights = lookup()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        } finally {
            busy = false
        }
    }

    fun pick(flight: FlightCandidateDto, onPick: (FlightCandidateDto) -> Unit) {
        flights = null
        onPick(flight)
    }
}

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
    hasAlternatives: Boolean,
    /** Changes whenever the route or date changes, so a list of another query is never offered. */
    queryKey: String,
    lookup: suspend (wholeCity: Boolean) -> List<FlightCandidateDto>,
    onPick: (FlightCandidateDto) -> Unit
) {
    val focus = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val results = remember(proposalId, queryKey) { ProposalFlightMatches() }

    fun load(whole: Boolean) {
        scope.launch { results.load { lookup(whole) } }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            OutlinedButton(
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                enabled = !results.busy,
                onClick = { load(false) },
                modifier = Modifier.testTag("travel-proposal-show-flights")
            ) {
                Text(strings.text(UiTextDiscovery.PROPOSAL_SHOW_FLIGHTS), style = MaterialTheme.typography.labelMedium)
            }
            if (hasAlternatives) {
                TextButton(
                    enabled = !results.busy,
                    onClick = { load(true) },
                    modifier = Modifier.testTag("travel-proposal-flights-whole-city")
                ) {
                    Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_WHOLE_CITY), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
        if (results.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (results.failed) Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_FAILED), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("travel-proposal-flights-failed"))
        else if (results.flights?.isEmpty() == true) Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_NONE), style = MaterialTheme.typography.bodySmall, modifier = Modifier.testTag("travel-proposal-flights-none"))
        val matches = results.flights.orEmpty()
        if (matches.isNotEmpty()) {
            val useFlight = strings.text(UiTextDiscovery.PROPOSAL_FLIGHTS_USE)
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 248.dp).testTag("travel-proposal-matches")) {
                items(matches, key = { "${it.providerCode}:${it.candidateId}" }) { flight ->
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        Modifier.fillMaxWidth().testTag("travel-proposal-flight-use-${flight.candidateId}")
                            .clickable(onClickLabel = useFlight, role = Role.Button) {
                                focus.clearFocus()
                                results.pick(flight, onPick)
                            }.heightIn(min = 48.dp).padding(horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Column(Modifier.weight(1f).testTag("travel-proposal-flight-${flight.candidateId}")) {
                            Text(flight.flightNumber, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                            Text("${flight.originIata} → ${flight.destinationIata}", style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Text("${flight.departureClock()} – ${flight.arrivalClock()}", style = MaterialTheme.typography.labelLarge)
                        Text("›",
                            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }
    }
}
