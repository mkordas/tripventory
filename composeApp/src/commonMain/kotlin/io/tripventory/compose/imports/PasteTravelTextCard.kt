package io.tripventory.compose.imports

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import io.tripventory.compose.CompactTimeField
import io.tripventory.compose.StepDateField
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.FlightApi
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextDiscovery
import io.tripventory.compose.UiTextAviation
import io.tripventory.compose.rememberToday
import io.tripventory.shared.api.AirportDto
import kotlinx.coroutines.delay
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.compose.UiStrings
import io.tripventory.compose.localizedTravelMode
import io.tripventory.shared.domain.TravelMode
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
    onError: (String) -> Unit = {},
    storyMode: Boolean = false,
    availabilityKnown: Boolean = false
) {
    val scope = rememberCoroutineScope()
    var available by remember(api, availabilityKnown) { mutableStateOf(availabilityKnown) }
    var lookupAvailable by remember(api) { mutableStateOf(false) }
    var text by remember(api) { mutableStateOf("") }
    var bookingText by remember(api) { mutableStateOf(false) }
    var showInfo by remember(api) { mutableStateOf(false) }
    var busy by remember(api) { mutableStateOf(false) }
    var proposals by remember(api) { mutableStateOf<List<StagedProposalDto>>(emptyList()) }
    var info by remember(api) { mutableStateOf<String?>(null) }
    var recording by remember(api) { mutableStateOf(false) }
    // Leaving the card mid-recording discards the clip so the microphone is released and nothing is kept.
    DisposableEffect(Unit) { onDispose { platformStopVoiceInput { } } }
    val voiceSupported = remember { platformVoiceInputSupported() }

    /** Sends the text, or the spoken clip, to the parser. The text stays in the box so it can be corrected and re-run. */
    var job by remember(api) { mutableStateOf<kotlinx.coroutines.Job?>(null) }

    fun parse(request: ParseTravelTextRequestDto) {
        busy = true
        job = scope.launch {
            runCatching { api.parseTravelText(request) }
                .onSuccess { result ->
                    result.transcript?.takeIf { it.isNotBlank() }?.let { heard -> text = if (text.isBlank()) heard else text.trimEnd() + "\n" + heard }
                    // The inbox is newest-first. Keep the legs of a newly parsed journey in travel order.
                    val inbox = runCatching { api.stagedProposals() }.getOrDefault(proposals)
                    proposals = (result.proposals + inbox).distinctBy { it.id }
                    info = if (result.proposals.isNotEmpty() && result.skipped == 0) null else buildString {
                        append(
                            when {
                                result.proposals.isNotEmpty() -> strings.text(UiTextDiscovery.PASTE_FOUND, result.proposals.size)
                                proposals.isNotEmpty() -> strings.text(UiTextDiscovery.PASTE_ALREADY)
                                else -> strings.text(UiTextDiscovery.PASTE_NONE)
                            }
                        )
                        if (result.skipped > 0) append(' ').append(strings.text(UiTextDiscovery.PASTE_SKIPPED, result.skipped))
                        if (result.skippedItems.isNotEmpty()) append(' ').append(strings.text(UiTextDiscovery.PASTE_SKIPPED_LIST, result.skippedItems.joinToString(", ")))
                    }
                }
                .onFailure {
                    // Stopping the wait is not an error; anything the server already staged is still listed.
                    if (it is kotlinx.coroutines.CancellationException) {
                        proposals = runCatching { api.stagedProposals() }.getOrDefault(proposals)
                        info = strings.text(UiTextDiscovery.PASTE_STOPPED)
                    } else onError(userFacingError(it, strings.text(UiTextDiscovery.PASTE_FAILED)).message)
                }
            busy = false
        }
    }

    val canSubmit = !busy && !recording && text.isNotBlank() && text.length <= MAX_TEXT
    fun submit() = parse(ParseTravelTextRequestDto(text, optedIn = true, booking = bookingText))
    LaunchedEffect(api, availabilityKnown) {
        available = availabilityKnown || runCatching { api.travelParserAvailable() }.getOrDefault(false)
        lookupAvailable = available && runCatching { api.proposalFlightLookupAvailable() }.getOrDefault(false)
        if (available) proposals = runCatching { api.stagedProposals() }.getOrDefault(emptyList())
    }
    if (!available) return

    Surface(
        shape = RoundedCornerShape(22.dp),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("paste-travel-text")
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(strings.text(if (storyMode) UiTextQuickCapture.STORY_TITLE else UiTextDiscovery.PASTE_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                IconButton(onClick = { showInfo = !showInfo }, modifier = Modifier.size(48.dp).testTag("paste-travel-text-info-button")) {
                    Icon(Icons.Filled.Info, contentDescription = strings.text(UiTextDiscovery.PASTE_INFO), modifier = Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (showInfo) {
                Text(strings.text(UiTextDiscovery.PASTE_INFO), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("paste-travel-text-info-note"))
            }
            Text(strings.text(if (storyMode) UiTextQuickCapture.STORY_HINT else UiTextDiscovery.PASTE_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (showInfo || bookingText) {
                FilterChip(
                    selected = bookingText,
                    onClick = { bookingText = !bookingText },
                    enabled = !busy && !recording,
                    label = { Text(strings.text(UiTextDiscovery.PASTE_BOOKING_MODE), style = MaterialTheme.typography.labelMedium) },
                    modifier = Modifier.testTag("paste-travel-text-booking")
                )
            }
            OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    isError = text.length > MAX_TEXT,
                    supportingText = { Text("${text.length} / $MAX_TEXT") },
                    label = { Text(strings.text(if (storyMode) UiTextQuickCapture.STORY_INPUT else UiTextDiscovery.PASTE_TEXT_LABEL)) },
                    minLines = 3,
                    // A long text scrolls inside the box instead of growing past the sheet and hiding the buttons.
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 104.dp)
                        .onPreviewKeyEvent { event ->
                            // Ctrl+Enter (Cmd+Enter on Mac) sends the text, like the button.
                            val send = event.type == KeyEventType.KeyDown && event.key == Key.Enter && (event.isCtrlPressed || event.isMetaPressed)
                            if (send && canSubmit) { submit(); true } else send
                        }
                        .testTag("paste-travel-text-input")
                )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (voiceSupported) {
                    OutlinedButton(
                        enabled = !busy,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("paste-travel-text-voice"),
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
                        val label = strings.text(if (recording) UiTextDiscovery.PASTE_VOICE_STOP else UiTextDiscovery.PASTE_VOICE)
                        MicGlyph(
                            recording = recording,
                            color = if (recording) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                }
                if (busy) {
                    OutlinedButton(
                        shape = RoundedCornerShape(50),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("paste-travel-text-stop"),
                        onClick = { job?.cancel() }
                    ) { Text(strings.text(UiTextDiscovery.PASTE_STOP), style = MaterialTheme.typography.labelLarge) }
                }
                FilledTonalButton(
                    enabled = canSubmit,
                    shape = RoundedCornerShape(50),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    modifier = Modifier.testTag("paste-travel-text-submit"),
                    // Pressing the button is the opt-in; the (i) note explains what happens to the text.
                    onClick = { submit() }
                ) {
                    if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Icon(Icons.Filled.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(strings.text(if (busy) UiTextDiscovery.PASTE_BUSY else UiTextDiscovery.PASTE_ACTION), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                }
            }
            if (recording) {
                Text(strings.text(UiTextDiscovery.PASTE_VOICE_RECORDING), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("paste-travel-text-recording"))
            }

            info?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("paste-travel-text-info")) }

            proposals.forEach { proposal ->
                androidx.compose.runtime.key(proposal.id) {
                    ProposalReviewCard(
                        api = api,
                        proposal = proposal,
                        strings = strings,
                        flightLookup = if (lookupAvailable) { origin, destination, date, whole -> api.proposalFlights(proposal.id, origin, destination, date, whole) } else null,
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
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ProposalReviewCard(
    api: FlightApi,
    proposal: StagedProposalDto,
    strings: UiStrings,
    flightLookup: (suspend (String?, String?, String?, Boolean) -> List<io.tripventory.shared.api.FlightCandidateDto>)?,
    onDismiss: () -> Unit,
    onConfirm: (ConfirmProposalRequestDto) -> Unit
) {
    val isFlight = proposal.type == "FLIGHT_PROPOSAL"
    var townOnly by remember(proposal.id) { mutableStateOf(emptySet<Int>()) }
    val historicalYear = proposal.startsOn?.take(4)?.toIntOrNull()
    val eligibleEquivalents = proposal.cityEquivalents.filter { (index, equivalent) ->
        val fromYear = equivalent.historicalFromYear
        proposal.placeIds.getOrNull(index) == equivalent.cityGeoEntityId &&
            equivalent.attractionGeoEntityId != equivalent.cityGeoEntityId &&
            (historicalYear == null || fromYear == null || historicalYear >= fromYear)
    }
    fun chosenTarget(index: Int): String? = eligibleEquivalents[index]?.let {
        if (index in townOnly) it.cityGeoEntityId else it.attractionGeoEntityId
    }
    var searchedAirport by remember(proposal.id) { mutableStateOf<AirportDto?>(null) }
    var originId by remember(proposal.id) { mutableStateOf(proposal.originOptions.firstOrNull()?.id.takeUnless { proposal.chooseOrigin }) }
    var destinationId by remember(proposal.id) { mutableStateOf(proposal.destinationOptions.firstOrNull()?.id.takeUnless { proposal.chooseDestination }) }
    var departureTime by remember(proposal.id) { mutableStateOf(proposal.departureClock.orEmpty()) }
    var arrivalTime by remember(proposal.id) { mutableStateOf(proposal.arrivalClock.orEmpty()) }
    var flightNumber by remember(proposal.id) { mutableStateOf(proposal.flightNumber.orEmpty()) }
    // The exact arrival day of a flight picked from the schedule; cleared when the user edits the times.
    var arrivalDate by remember(proposal.id) { mutableStateOf<String?>(null) }
    // The missing day, month or year is picked with the standard tap-only step picker (never typed).
    var picked by remember(proposal.id) { mutableStateOf("") }
    val needsDate = proposal.yearUnknown || proposal.dayUnknown || proposal.dateUnknown
    val monthPrefix = proposal.startsOn?.take(7).orEmpty()
    val dateOk = when {
        !needsDate -> true
        picked.isBlank() -> false
        // The picked day must agree with what the text did state (its month and day, or its month).
        proposal.yearUnknown -> picked.drop(5) == proposal.startsOn?.drop(5)
        proposal.dayUnknown -> picked.startsWith(monthPrefix)
        else -> true
    }
    val routeOk = (!proposal.chooseOrigin || originId != null) && (!proposal.chooseDestination || destinationId != null) &&
        (originId == null || originId != destinationId)
    var pickedSchedule by remember(proposal.id) { mutableStateOf(false) }
    fun clearSchedule() {
        if (!pickedSchedule) return
        pickedSchedule = false
        arrivalDate = null
        departureTime = proposal.departureClock.orEmpty()
        arrivalTime = proposal.arrivalClock.orEmpty()
        flightNumber = proposal.flightNumber.orEmpty()
    }
    val today = rememberToday().toString()
    val timesOk = validProposalTimes(proposal.needsTimes, picked.takeIf { needsDate && dateOk }, today, departureTime, arrivalTime)
    val originCode = if (proposal.searchOrigin) searchedAirport?.iataCode ?: "…"
        else proposal.originOptions.firstOrNull { it.id == originId }?.code ?: proposal.placeLabels.getOrElse(0) { "" }
    val destinationCode = if (proposal.searchDestination) searchedAirport?.iataCode ?: "…"
        else proposal.destinationOptions.firstOrNull { it.id == destinationId }?.code ?: proposal.placeLabels.lastOrNull().orEmpty()
    val title = when (proposal.type) {
        "FLIGHT_PROPOSAL" -> strings.text(UiTextDiscovery.PROPOSAL_FLIGHT, originCode, destinationCode)
        "TRIP_PROPOSAL" -> {
            val route = proposal.placeLabels.joinToString(" → ")
            proposal.travelMode?.let { localizedTravelMode(strings, TravelMode.fromApi(it)) + " · " + route } ?: route
        }
        else -> strings.text(UiTextDiscovery.PROPOSAL_VISIT, proposal.placeLabels.getOrElse(0) { "" })
    }
    val months = strings.text(UiTextDiscovery.PROPOSAL_MONTHS).split(',')
    fun monthName(month: String) = months.getOrNull((month.toIntOrNull() ?: 0) - 1)?.trim().orEmpty()
    val dates = when {
        proposal.dateUnknown && proposal.knownYear != null -> proposal.knownYear.toString()
        proposal.dateUnknown || proposal.datePrecision == "UNKNOWN" -> ""
        // Placeholders are not facts: show only what the text actually stated, with the month spelled out.
        proposal.yearUnknown -> proposal.startsOn?.let { "${it.substring(8, 10).trimStart('0')} ${monthName(it.substring(5, 7))}" }.orEmpty()
        proposal.dayUnknown || proposal.datePrecision == "MONTH" -> "${monthName(monthPrefix.drop(5))} ${monthPrefix.take(4)}"
        proposal.datePrecision == "YEAR" -> proposal.startsOn?.take(4).orEmpty()
        else -> listOfNotNull(proposal.startsOn, proposal.endsOn?.takeIf { it != proposal.startsOn }).joinToString(" – ")
    }
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag("travel-proposal-${proposal.id}")
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            FlowRow(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically
            ) {
                Text(title, Modifier.padding(end = 8.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (dates.isNotEmpty() && picked.isBlank()) Text(dates, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            eligibleEquivalents.entries.sortedBy { it.key }.forEach { (index, equivalent) ->
                io.tripventory.compose.story.CityEquivalentBanner(
                    cityName = proposal.placeLabels.getOrElse(index) { equivalent.cityName },
                    equivalent = equivalent,
                    justTheTown = index in townOnly,
                    onToggleJustTheTown = { townOnly = if (index in townOnly) townOnly - index else townOnly + index },
                    occurrenceSuffix = "-${proposal.id}-$index",
                )
            }
            if (proposal.overlappingActivityIds.isNotEmpty()) {
                Text(strings.text(UiTextDiscovery.PROPOSAL_OVERLAP), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (isFlight) {
                if (proposal.searchOrigin) {
                    MissingAirport(api, strings, strings.text(UiTextDiscovery.PROPOSAL_FROM), searchedAirport) {
                        clearSchedule()
                        searchedAirport = it
                        originId = it?.geoEntityId
                    }
                } else RouteEnd(strings, strings.text(UiTextDiscovery.PROPOSAL_FROM), proposal.originOptions, originId, proposal.chooseOrigin) {
                    if (originId != it) clearSchedule()
                    originId = it
                }
                if (proposal.searchDestination) {
                    MissingAirport(api, strings, strings.text(UiTextDiscovery.PROPOSAL_TO), searchedAirport) {
                        clearSchedule()
                        searchedAirport = it
                        destinationId = it?.geoEntityId
                    }
                } else RouteEnd(strings, strings.text(UiTextDiscovery.PROPOSAL_TO), proposal.destinationOptions, destinationId, proposal.chooseDestination) {
                    if (destinationId != it) clearSchedule()
                    destinationId = it
                }
                if (needsDate) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        StepDateField(
                            picked, { if (picked != it) clearSchedule(); picked = it },
                            strings.text(UiTextDiscovery.PROPOSAL_DATE), "travel-proposal-date",
                            allowFuture = true, optional = false, compact = true
                        )
                        if (picked.isNotBlank() && !dateOk) {
                            Text(strings.text(UiTextDiscovery.PROPOSAL_DATE_MISMATCH), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
                if (flightLookup != null && routeOk && dateOk) {
                    ProposalFlightPicker(
                        proposalId = proposal.id,
                        strings = strings,
                        hasAlternatives = proposal.originOptions.hasOtherAirport(originId, proposal.chooseOrigin) ||
                            proposal.destinationOptions.hasOtherAirport(destinationId, proposal.chooseDestination),
                        queryKey = "$originId|$destinationId|${picked.takeIf { needsDate }}",
                        lookup = { whole -> flightLookup(originId, destinationId, picked.takeIf { needsDate }, whole) },
                        onPick = { flight ->
                            pickedSchedule = true
                            flightNumber = flight.flightNumber
                            departureTime = flight.departureClock()
                            arrivalTime = flight.arrivalClock()
                            arrivalDate = flight.scheduledArrival.localDateTime.take(10)
                            proposal.originOptions.firstOrNull { it.code == flight.originIata }?.let { originId = it.id }
                            proposal.destinationOptions.firstOrNull { it.code == flight.destinationIata }?.let { destinationId = it.id }
                        }
                    )
                }
                FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    LabelledCell(strings.text(UiTextDiscovery.PROPOSAL_DEPARTURE_TIME)) {
                        CompactTimeField(departureTime, strings.text(UiTextDiscovery.PROPOSAL_DEPARTURE_TIME), "travel-proposal-departure-time", false) { departureTime = it; arrivalDate = null }
                    }
                    LabelledCell(strings.text(UiTextDiscovery.PROPOSAL_ARRIVAL_TIME)) {
                        CompactTimeField(arrivalTime, strings.text(UiTextDiscovery.PROPOSAL_ARRIVAL_TIME), "travel-proposal-arrival-time", false) { arrivalTime = it; arrivalDate = null }
                    }
                    LabelledCell(strings.text(UiTextDiscovery.PROPOSAL_FLIGHT_NUMBER)) {
                        CompactTextPill(flightNumber, { flightNumber = it.filter(Char::isLetterOrDigit).take(8).uppercase() }, "LO282", 96.dp, "travel-proposal-flight-number")
                    }
                }
                if (!timesOk) {
                    Text(strings.text(UiTextDiscovery.PROPOSAL_NEEDS_TIMES), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            when (proposal.passengerNameVerdict) {
                "MATCH" -> Text(
                    strings.text(UiTextDiscovery.PROPOSAL_BOOKED_FOR_YOU),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("travel-proposal-passenger-match")
                )
                "OTHER_NAME" -> Text(
                    strings.text(UiTextDiscovery.PROPOSAL_PASSENGER_OTHER),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag("travel-proposal-passenger-other")
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val passengerMatches: Boolean? = when {
                    proposal.passengerNameVerdict == "MATCH" -> null
                    proposal.needsPassengerNameConfirmation -> true
                    else -> null
                }
                fun confirm(passenger: Boolean?) = onConfirm(
                    ConfirmProposalRequestDto(
                        passengerNameMatches = passenger,
                        originAirportId = originId.takeIf { isFlight && (proposal.chooseOrigin || it != proposal.originOptions.firstOrNull()?.id) },
                        destinationAirportId = destinationId.takeIf { isFlight && (proposal.chooseDestination || it != proposal.destinationOptions.firstOrNull()?.id) },
                        departureTime = departureTime.takeIf { isFlight && it.isNotBlank() },
                        arrivalTime = arrivalTime.takeIf { isFlight && it.isNotBlank() },
                        flightNumber = flightNumber.takeIf { isFlight && it != proposal.flightNumber.orEmpty() },
                        year = picked.take(4).toIntOrNull().takeIf { proposal.yearUnknown },
                        date = picked.takeIf { proposal.dayUnknown || proposal.dateUnknown },
                        arrivalDate = arrivalDate.takeIf { isFlight && arrivalTime.isNotBlank() },
                        visitTargetId = chosenTarget(0).takeIf { proposal.type == "VISIT_PROPOSAL" },
                        tripStopVisitTargets = if (proposal.type == "TRIP_PROPOSAL")
                            eligibleEquivalents.keys.mapNotNull { index -> chosenTarget(index)?.let { index to it } }.toMap()
                        else emptyMap()
                    )
                )
                if (proposal.needsPassengerNameConfirmation) {
                    Button(
                        enabled = timesOk && dateOk && routeOk,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("travel-proposal-passenger-yes"),
                        onClick = { confirm(true) }
                    ) { Text(strings.text(UiTextDiscovery.PROPOSAL_PASSENGER_YES)) }
                } else {
                    Button(
                        enabled = timesOk && dateOk && routeOk,
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                        modifier = Modifier.testTag("travel-proposal-confirm"),
                        onClick = { confirm(passengerMatches) }
                    ) { Text(strings.text(UiTextDiscovery.PROPOSAL_CONFIRM)) }
                }
                TextButton(onClick = onDismiss, modifier = Modifier.testTag("travel-proposal-dismiss")) {
                    val label = if (proposal.needsPassengerNameConfirmation) UiTextDiscovery.PROPOSAL_PASSENGER_NO
                    else UiTextDiscovery.ACTION_DISMISS
                    Text(strings.text(label))
                }
            }
        }
    }
}

/** A small caption above a compact control, so all three cells of the times row line up. */
@Composable
private fun LabelledCell(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        content()
    }
}

/** A one-line text pill with the same height and look as the time pills. */
@Composable
private fun CompactTextPill(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    width: androidx.compose.ui.unit.Dp,
    tag: String,
    keyboardType: KeyboardType = KeyboardType.Text
) {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHighest, modifier = Modifier.height(32.dp).width(width)) {
        Box(Modifier.padding(horizontal = 12.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
                textStyle = MaterialTheme.typography.labelMedium.copy(color = MaterialTheme.colorScheme.onSurface),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().testTag(tag),
                decorationBox = { inner ->
                    if (value.isEmpty()) Text(placeholder, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
                    inner()
                }
            )
        }
    }
}

@Composable
private fun MissingAirport(
    api: FlightApi,
    strings: UiStrings,
    label: String,
    selected: AirportDto?,
    onSelect: (AirportDto?) -> Unit
) {
    val focus = LocalFocusManager.current
    if (selected != null) {
        TextButton(onClick = { focus.clearFocus(); onSelect(null) }) {
            Text("$label · ${selected.iataCode} · ${selected.name} ▾", style = MaterialTheme.typography.labelMedium)
        }
        return
    }
    var query by remember { mutableStateOf("") }
    val term = query.trim()
    var matches by remember(term) { mutableStateOf<List<AirportDto>?>(null) }
    var failed by remember(term) { mutableStateOf(false) }
    LaunchedEffect(term) {
        if (term.length < 2) return@LaunchedEffect
        delay(220)
        try {
            matches = api.searchAirports(term).filter { !it.iataCode.isNullOrBlank() && it.lifecycleStatus == "ACTIVE" }
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    OutlinedTextField(
        value = query, onValueChange = { query = it.take(100) }, singleLine = true,
        label = { Text(label) }, placeholder = { Text(strings.text(UiTextAviation.AIRPORT_SEARCH)) },
        modifier = Modifier.fillMaxWidth().testTag("travel-proposal-airport-search")
    )
    when {
        failed -> Text(strings.text(UiText.GENERIC_ERROR), color = MaterialTheme.colorScheme.error)
        term.length < 2 -> Unit
        matches == null -> androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth())
        matches.isNullOrEmpty() -> Text(strings.text(UiTextAviation.AIRPORT_SEARCH_EMPTY), style = MaterialTheme.typography.bodySmall)
        else -> LazyColumn(Modifier.fillMaxWidth().heightIn(max = 192.dp)) {
            items(matches.orEmpty(), key = { it.geoEntityId }) { airport ->
                TextButton(
                    onClick = { focus.clearFocus(); onSelect(airport) },
                    modifier = Modifier.fillMaxWidth().testTag("travel-proposal-search-${airport.iataCode}")
                ) {
                    Text("${airport.iataCode} · ${airport.name}", Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Country choices need names alongside codes. City alternatives fit in a row of chips. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RouteEnd(
    strings: UiStrings,
    label: String,
    options: List<AirportOptionDto>,
    selectedId: String?,
    country: Boolean,
    onSelect: (String) -> Unit
) {
    if (options.isEmpty()) return
    val selected = options.firstOrNull { it.id == selectedId }
    if (country) {
        var expanded by remember(options) { mutableStateOf(selected == null) }
        val focus = LocalFocusManager.current
        Column {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (selected == null) {
                    Text(
                        "${strings.text(UiTextDiscovery.PROPOSAL_CHOOSE_AIRPORT)} · ${options.size}",
                        Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                } else {
                    TextButton(onClick = { expanded = !expanded }) {
                        Text("${selected.code} · ${selected.name}  ${if (expanded) "▴" else "▾"}", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            if (expanded) {
                LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 216.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow, RoundedCornerShape(12.dp))
                ) {
                    items(options, key = { it.id }) { option ->
                        Row(
                            Modifier.fillMaxWidth().testTag("travel-proposal-airport-${option.code}")
                                .clickable { focus.clearFocus(); onSelect(option.id); expanded = false }
                                .heightIn(min = 48.dp).padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(option.code, Modifier.width(48.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                            Text(option.name, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        return
    }
    if (selected == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(44.dp))
            if (options.size == 1) {
                Text(selected.code, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
            } else {
                options.forEach { option ->
                    FilterChip(
                        selected = option.id == selected.id,
                        onClick = { onSelect(option.id) },
                        label = { Text(option.code, style = MaterialTheme.typography.labelMedium) },
                        modifier = Modifier.testTag("travel-proposal-airport-${option.code}")
                    )
                }
            }
        }
        Text(selected.name, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 44.dp))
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
