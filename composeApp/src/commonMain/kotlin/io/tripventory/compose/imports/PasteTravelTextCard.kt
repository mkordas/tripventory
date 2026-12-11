package io.tripventory.compose.imports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiStrings
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.ConfirmProposalRequestDto
import io.tripventory.shared.api.ParseTravelTextRequestDto
import io.tripventory.shared.api.StagedProposalDto
import kotlinx.coroutines.launch

private const val MAX_TEXT = 20_000

/**
 * TV-264: opt-in paste card for booking emails and free-text travel notes. The text is sent once to the server's AI
 * parser and never kept; only the verified suggestions come back as Tier C cards (Confirm / Edit / Dismiss).
 * Nothing is added to the travel log until the user confirms. Hidden when the server has no parser configured.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PasteTravelTextCard(
    api: FlightApi,
    strings: UiStrings,
    onAdded: () -> Unit = {},
    onMessage: (String) -> Unit = {},
    onError: (String) -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    var available by remember(api) { mutableStateOf(false) }
    var text by remember(api) { mutableStateOf("") }
    var optedIn by remember(api) { mutableStateOf(false) }
    var booking by remember(api) { mutableStateOf(false) }
    var busy by remember(api) { mutableStateOf(false) }
    var proposals by remember(api) { mutableStateOf<List<StagedProposalDto>>(emptyList()) }
    var info by remember(api) { mutableStateOf<String?>(null) }

    LaunchedEffect(api) {
        available = runCatching { api.travelParserAvailable() }.getOrDefault(false)
        if (available) proposals = runCatching { api.stagedProposals() }.getOrDefault(emptyList())
    }
    if (!available) return

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("paste-travel-text")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(strings.text(UiTextDiscovery.PASTE_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(strings.text(UiTextDiscovery.PASTE_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                isError = text.length > MAX_TEXT,
                supportingText = { Text("${text.length} / $MAX_TEXT") },
                label = { Text(strings.text(UiTextDiscovery.PASTE_TEXT_LABEL)) },
                minLines = 4,
                modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp).testTag("paste-travel-text-input")
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = booking, onCheckedChange = { booking = it }, modifier = Modifier.testTag("paste-travel-text-booking"))
                Text(strings.text(UiTextDiscovery.PASTE_BOOKING), style = MaterialTheme.typography.bodyMedium)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = optedIn, onCheckedChange = { optedIn = it }, modifier = Modifier.testTag("paste-travel-text-opt-in"))
                Text(strings.text(UiTextDiscovery.PASTE_OPT_IN), style = MaterialTheme.typography.bodyMedium)
            }
            Button(
                enabled = !busy && optedIn && text.isNotBlank() && text.length <= MAX_TEXT,
                modifier = Modifier.testTag("paste-travel-text-submit"),
                onClick = {
                    busy = true
                    scope.launch {
                        runCatching { api.parseTravelText(ParseTravelTextRequestDto(text, optedIn = true, booking = booking)) }
                            .onSuccess { result ->
                                // The pasted text is dropped as soon as it has been staged.
                                text = ""
                                optedIn = false
                                proposals = runCatching { api.stagedProposals() }.getOrDefault(result.proposals)
                                info = buildString {
                                    append(
                                        if (result.proposals.isEmpty()) strings.text(UiTextDiscovery.PASTE_NONE)
                                        else strings.text(UiTextDiscovery.PASTE_FOUND, result.proposals.size)
                                    )
                                    if (result.skipped > 0) append(' ').append(strings.text(UiTextDiscovery.PASTE_SKIPPED, result.skipped))
                                }
                            }
                            .onFailure { onError(userFacingError(it, strings.text(UiTextDiscovery.PASTE_FAILED)).message) }
                        busy = false
                    }
                }
            ) { Text(strings.text(if (busy) UiTextDiscovery.PASTE_BUSY else UiTextDiscovery.PASTE_ACTION)) }

            info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("paste-travel-text-info")) }

            proposals.forEach { proposal ->
                ProposalReviewCard(
                    proposal = proposal,
                    strings = strings,
                    onDismiss = {
                        scope.launch {
                            runCatching { api.dismissProposal(proposal.id) }
                                .onSuccess { proposals = proposals.filterNot { it.id == proposal.id }; onMessage(strings.text(UiTextDiscovery.PROPOSAL_DISMISSED)) }
                                .onFailure { onError(userFacingError(it, strings.text(UiTextDiscovery.PROPOSAL_FAILED)).message) }
                        }
                    },
                    onConfirm = { request ->
                        scope.launch {
                            runCatching { api.confirmProposal(proposal.id, request) }
                                .onSuccess {
                                    proposals = proposals.filterNot { it.id == proposal.id }
                                    onMessage(strings.text(UiTextDiscovery.PROPOSAL_CONFIRMED))
                                    onAdded()
                                }
                                .onFailure { onError(userFacingError(it, strings.text(UiTextDiscovery.PROPOSAL_FAILED)).message) }
                        }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalReviewCard(
    proposal: StagedProposalDto,
    strings: UiStrings,
    onDismiss: () -> Unit,
    onConfirm: (ConfirmProposalRequestDto) -> Unit
) {
    val isFlight = proposal.type == "FLIGHT_PROPOSAL"
    var editing by remember(proposal.id) { mutableStateOf(false) }
    var departure by remember(proposal.id) { mutableStateOf(proposal.startsOn.orEmpty()) }
    var arrival by remember(proposal.id) { mutableStateOf(proposal.endsOn ?: proposal.startsOn.orEmpty()) }
    var flightNumber by remember(proposal.id) { mutableStateOf(proposal.flightNumber.orEmpty()) }
    var passengerIsMe by remember(proposal.id) { mutableStateOf(false) }
    val title = if (isFlight) {
        strings.text(UiTextDiscovery.PROPOSAL_FLIGHT, proposal.placeLabels.getOrElse(0) { "" }, proposal.placeLabels.getOrElse(1) { "" })
    } else {
        strings.text(UiTextDiscovery.PROPOSAL_VISIT, proposal.placeLabels.getOrElse(0) { "" })
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("travel-proposal-${proposal.id}")
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                listOfNotNull(proposal.startsOn, proposal.endsOn?.takeIf { it != proposal.startsOn }, proposal.flightNumber).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (proposal.overlappingActivityIds.isNotEmpty()) {
                Text(strings.text(UiTextDiscovery.PROPOSAL_OVERLAP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (editing) {
                OutlinedTextField(departure, { departure = it.take(10) }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_DATE)) }, singleLine = true, modifier = Modifier.fillMaxWidth().testTag("travel-proposal-date"))
                if (isFlight) {
                    OutlinedTextField(arrival, { arrival = it.take(10) }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_DATE)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(flightNumber, { flightNumber = it.take(8) }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHT_NUMBER)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
            }
            if (proposal.needsPassengerNameConfirmation) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = passengerIsMe, onCheckedChange = { passengerIsMe = it }, modifier = Modifier.testTag("travel-proposal-passenger"))
                    Text(strings.text(UiTextDiscovery.PROPOSAL_PASSENGER), style = MaterialTheme.typography.bodyMedium)
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !proposal.needsPassengerNameConfirmation || passengerIsMe,
                    modifier = Modifier.testTag("travel-proposal-confirm"),
                    onClick = {
                        val edit = editing
                        onConfirm(
                            ConfirmProposalRequestDto(
                                passengerNameMatches = if (proposal.needsPassengerNameConfirmation) true else null,
                                departureDate = departure.takeIf { edit && isFlight && it != proposal.startsOn },
                                arrivalDate = arrival.takeIf { edit && isFlight && it != (proposal.endsOn ?: proposal.startsOn) },
                                flightNumber = flightNumber.takeIf { edit && isFlight && it != proposal.flightNumber.orEmpty() },
                                visitDate = departure.takeIf { edit && !isFlight && it != proposal.startsOn }
                            )
                        )
                    }
                ) { Text(strings.text(if (editing) UiTextDiscovery.PROPOSAL_SAVE_EDIT else UiTextDiscovery.PROPOSAL_CONFIRM)) }
                if (!editing) {
                    OutlinedButton(onClick = { editing = true }, modifier = Modifier.testTag("travel-proposal-edit")) { Text(strings.text(UiTextDiscovery.PROPOSAL_EDIT)) }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("travel-proposal-dismiss")) { Text(strings.text(UiTextDiscovery.ACTION_DISMISS)) }
            }
        }
    }
}
