package io.tripventory.compose.imports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Search
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedIconButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiStrings
import io.tripventory.compose.platformStartVoiceInput
import io.tripventory.compose.platformStopVoiceInput
import io.tripventory.compose.platformVoiceInputSupported
import io.tripventory.compose.common.userFacingError
import io.tripventory.shared.api.AirportOptionDto
import io.tripventory.shared.api.ConfirmProposalRequestDto
import io.tripventory.shared.api.ParseTravelTextRequestDto
import io.tripventory.shared.api.StagedProposalDto
import kotlinx.coroutines.launch

private const val MAX_TEXT = 20_000

/**
 * TV-264: opt-in paste card for booking emails and free-text travel notes. The text is sent once to the server's AI
 * parser and never kept; only the verified suggestions come back as Tier C cards (Confirm / Dismiss).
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
    var showInfo by remember(api) { mutableStateOf(false) }
    var busy by remember(api) { mutableStateOf(false) }
    var proposals by remember(api) { mutableStateOf<List<StagedProposalDto>>(emptyList()) }
    var info by remember(api) { mutableStateOf<String?>(null) }
    var recording by remember(api) { mutableStateOf(false) }
    val voiceSupported = remember { platformVoiceInputSupported() }

    /** Sends the text, or the spoken clip, to the parser. The text stays in the box so it can be corrected and re-run. */
    fun parse(request: ParseTravelTextRequestDto) {
        busy = true
        scope.launch {
            runCatching { api.parseTravelText(request) }
                .onSuccess { result ->
                    result.transcript?.takeIf { it.isNotBlank() }?.let { heard -> text = if (text.isBlank()) heard else text.trimEnd() + "\n" + heard }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(UiTextDiscovery.PASTE_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { showInfo = !showInfo }, modifier = Modifier.size(24.dp).testTag("paste-travel-text-info-button")) {
                    Icon(Icons.Filled.Info, contentDescription = strings.text(UiTextDiscovery.PASTE_INFO), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (showInfo) {
                Text(strings.text(UiTextDiscovery.PASTE_INFO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("paste-travel-text-info-note"))
            }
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
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                FilledTonalButton(
                    enabled = !busy && !recording && text.isNotBlank() && text.length <= MAX_TEXT,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    modifier = Modifier.height(40.dp).testTag("paste-travel-text-submit"),
                    // Pressing the button is the opt-in; the (i) note explains what happens to the text.
                    onClick = { parse(ParseTravelTextRequestDto(text, optedIn = true)) }
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.text(if (busy) UiTextDiscovery.PASTE_BUSY else UiTextDiscovery.PASTE_ACTION), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
                if (voiceSupported) {
                    OutlinedIconButton(
                        enabled = !busy,
                        modifier = Modifier.size(40.dp).testTag("paste-travel-text-voice"),
                        border = BorderStroke(1.dp, if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.outline),
                        onClick = {
                            if (!recording) {
                                platformStartVoiceInput { started ->
                                    recording = started
                                    if (!started) onError(strings.text(UiTextDiscovery.PASTE_VOICE_DENIED))
                                }
                            } else {
                                recording = false
                                busy = true
                                platformStopVoiceInput { clip ->
                                    busy = false
                                    if (clip == null) onError(strings.text(UiTextDiscovery.PASTE_FAILED))
                                    else parse(ParseTravelTextRequestDto(optedIn = true, audioBase64 = clip.base64, audioMimeType = clip.mimeType))
                                }
                            }
                        }
                    ) {
                        // The label is for screen readers; sighted users see only the small glyph (a square while recording).
                        val label = strings.text(if (recording) UiTextDiscovery.PASTE_VOICE_STOP else UiTextDiscovery.PASTE_VOICE)
                        MicGlyph(
                            recording = recording,
                            color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp).semantics { contentDescription = label }
                        )
                    }
                }
            }
            if (recording) {
                Text(strings.text(UiTextDiscovery.PASTE_VOICE_RECORDING), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("paste-travel-text-recording"))
            }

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
    var originId by remember(proposal.id) { mutableStateOf(proposal.originOptions.firstOrNull()?.id) }
    var destinationId by remember(proposal.id) { mutableStateOf(proposal.destinationOptions.firstOrNull()?.id) }
    var departureTime by remember(proposal.id) { mutableStateOf("") }
    var arrivalTime by remember(proposal.id) { mutableStateOf("") }
    var flightNumber by remember(proposal.id) { mutableStateOf(proposal.flightNumber.orEmpty()) }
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
            if (isFlight) {
                AirportChoice(proposal.originOptions, originId) { originId = it }
                AirportChoice(proposal.destinationOptions, destinationId) { destinationId = it }
                Text(strings.text(UiTextDiscovery.PROPOSAL_OPTIONAL_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(departureTime, { departureTime = it.take(5) }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_DEPARTURE_TIME)) }, singleLine = true, modifier = Modifier.width(170.dp).testTag("travel-proposal-departure-time"))
                    OutlinedTextField(arrivalTime, { arrivalTime = it.take(5) }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_ARRIVAL_TIME)) }, singleLine = true, modifier = Modifier.width(170.dp).testTag("travel-proposal-arrival-time"))
                    OutlinedTextField(flightNumber, { flightNumber = it.take(8).uppercase() }, label = { Text(strings.text(UiTextDiscovery.PROPOSAL_FLIGHT_NUMBER)) }, singleLine = true, modifier = Modifier.width(150.dp).testTag("travel-proposal-flight-number"))
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    modifier = Modifier.testTag("travel-proposal-confirm"),
                    onClick = {
                        onConfirm(
                            ConfirmProposalRequestDto(
                                passengerNameMatches = true,
                                originAirportId = originId.takeIf { isFlight && it != proposal.originOptions.firstOrNull()?.id },
                                destinationAirportId = destinationId.takeIf { isFlight && it != proposal.destinationOptions.firstOrNull()?.id },
                                departureTime = departureTime.takeIf { isFlight && it.isNotBlank() },
                                arrivalTime = arrivalTime.takeIf { isFlight && it.isNotBlank() },
                                flightNumber = flightNumber.takeIf { isFlight && it != proposal.flightNumber.orEmpty() }
                            )
                        )
                    }
                ) { Text(strings.text(UiTextDiscovery.PROPOSAL_CONFIRM)) }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("travel-proposal-dismiss")) { Text(strings.text(UiTextDiscovery.ACTION_DISMISS)) }
            }
        }
    }
}

/** The proposed airport and its siblings in the same city as chips; with a single airport it is just a label. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun AirportChoice(options: List<AirportOptionDto>, selectedId: String?, onSelect: (String) -> Unit) {
    if (options.isEmpty()) return
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        options.forEach { option ->
            FilterChip(
                selected = option.id == selectedId,
                onClick = { onSelect(option.id) },
                label = { Text(option.code + " · " + option.name, maxLines = 1) },
                modifier = Modifier.testTag("travel-proposal-airport-${option.code}")
            )
        }
    }
}

/** A small microphone drawn from basic shapes (the core icon set has none); a filled square while recording. */
@Composable
private fun MicGlyph(recording: Boolean, color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        if (recording) {
            drawRoundRect(color, topLeft = Offset(w * 0.22f, h * 0.22f), size = Size(w * 0.56f, h * 0.56f), cornerRadius = CornerRadius(w * 0.08f))
            return@Canvas
        }
        val stroke = Stroke(width = w * 0.09f, cap = StrokeCap.Round)
        drawRoundRect(color, topLeft = Offset(w * 0.36f, h * 0.04f), size = Size(w * 0.28f, h * 0.52f), cornerRadius = CornerRadius(w * 0.14f))
        drawArc(color, startAngle = 0f, sweepAngle = 180f, useCenter = false, topLeft = Offset(w * 0.2f, h * 0.2f), size = Size(w * 0.6f, h * 0.52f), style = stroke)
        drawLine(color, Offset(w * 0.5f, h * 0.72f), Offset(w * 0.5f, h * 0.92f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
        drawLine(color, Offset(w * 0.32f, h * 0.93f), Offset(w * 0.68f, h * 0.93f), strokeWidth = w * 0.09f, cap = StrokeCap.Round)
    }
}
