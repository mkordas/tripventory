package io.tripventory.compose

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.IconButton
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.material3.Icon
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.common.userFacingError
import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.displayRarity
import io.tripventory.shared.api.DiscoveryPromptDto
import io.tripventory.shared.api.PlaceDto
import kotlinx.coroutines.launch

/**
 * TV-352/359: the open Discovery questions for an exact flight, road trip or GPX candidate, with the producer's wording and actions.
 * Tier C: nothing is applied until the user taps; a stay answer goes through the existing stay override and Dismiss through the inbox's dismissal.
 * No new scan: the list is the producer's own, filtered by the exact source ids it supplies.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun FlightDiscoveryPrompts(
    flightId: String,
    api: FlightApi,
    strings: UiStrings,
    airports: Map<String, AirportSnapshotEntryDto>,
    travelApi: TravelDataApi?,
    onOpenEntity: ((String) -> Unit)?,
    stayRevision: Int,
    onFlightChanged: () -> Unit,
    onVisitChanged: () -> Unit,
    sourceKey: String = flightId,
    selectPrompts: (List<DiscoveryPromptDto>) -> List<DiscoveryPromptDto> = { prompts ->
        DiscoveryPromptLogic.forFlight(prompts, flightId)
    },
    cardTag: String = "flight-discovery-prompts",
    onAddAirportTrip: ((List<PlaceDto>) -> Unit)? = null
) {
    var prompts by remember(sourceKey, api) { mutableStateOf<List<DiscoveryPromptDto>>(emptyList()) }
    var busy by remember(sourceKey, api) { mutableStateOf(false) }
    var notice by remember(sourceKey, api) { mutableStateOf<String?>(null) }
    var error by remember(sourceKey, api) { mutableStateOf<String?>(null) }
    var airportCard by remember(sourceKey, api) { mutableStateOf<String?>(null) }
    var sightCard by remember(sourceKey, api) { mutableStateOf<DiscoveryPromptLogic.Segment.Sight?>(null) }
    var sightCardCategory by remember(sourceKey, api) { mutableStateOf(CollectibleCategory.LANDMARK) }
    var visitFor by remember(sourceKey, api) { mutableStateOf<DiscoveryPromptDto?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun reload() {
        runCatching { api.discoveryPrompts() }
            .onSuccess { prompts = selectPrompts(it.prompts) }
        // A failed load stays silent: most flights have no question, so an error card on every page would only be noise.
    }
    // Reloads when this card or the country card changed the stay decision (the shared revision).
    LaunchedEffect(sourceKey, api, stayRevision) { reload() }

    fun run(action: suspend () -> Unit, changed: Boolean) {
        busy = true
        error = null
        scope.launch {
            val result = runCatching { action() }
            result.onSuccess { if (changed) onFlightChanged() }
                .onFailure { error = userFacingError(it, strings.text(UiText.GENERIC_ERROR)).message }
            // A changed flight bumps the shared revision, which reloads this card; anything else reloads here.
            if (!changed || result.isFailure) reload()
            busy = false
        }
    }

    notice?.let {
        Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.testTag("flight-discovery-visit-saved"))
    }
    if (prompts.isEmpty() && error == null) return
    Card(
        // Same surface as the other panels of the flight page.
        shape = MaterialTheme.shapes.medium,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth().testTag(cardTag)
    ) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Default.Star, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                Text(strings.text(UiTextDiscovery.CONTEXT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text(prompts.size.toString(), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Reserve space for translated action labels and larger accessibility font scales.
                val wide = maxWidth >= 740.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    prompts.forEachIndexed { index, prompt ->
                        key(prompt.key) {
                            val interval = DiscoveryPromptLogic.nearbyInterval(prompt)
                            val previous = prompts.getOrNull(index - 1)?.let(DiscoveryPromptLogic::nearbyInterval)
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.65f))
                            if (interval != null && interval != previous) {
                                Text(
                                    strings.text(UiTextDiscovery.NEARBY_INTERVAL, DiscoveryPromptLogic.duration(interval.minutes)),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 4.dp).testTag("flight-discovery-interval")
                                )
                            }
                            val pin = DiscoveryPromptLogic.pinOf(prompt)
                            val message: @Composable () -> Unit = {
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    DiscoveryPromptContent(
                                        prompt = prompt,
                                        strings = strings,
                                        sightCategory = pin,
                                        airportTier = { iata -> airports[iata]?.displayRarity()?.tier },
                                        onAirport = { airportCard = it },
                                        onSight = { sight -> sightCard = sight; sightCardCategory = pin },
                                        modifier = Modifier.testTag("flight-discovery-sentence"),
                                        distanceOnly = interval != null
                                    )
                                    DiscoveryPromptLogic.defaultNote(prompt)?.let {
                                        Text(strings.text(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                            }
                            val dismiss = { run({ api.dismissDiscoveryPrompt(prompt.key) }, changed = false) }
                            val actions: @Composable () -> Unit = {
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
                                    if (DiscoveryPromptLogic.canAnswerStay(prompt)) {
                                        FilledTonalButton(
                                            enabled = !busy,
                                            colors = ButtonDefaults.filledTonalButtonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest, contentColor = MaterialTheme.colorScheme.onSurface),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            onClick = { run({ api.setFlightStayOverride(prompt.flightId, "COUNT") }, changed = true) },
                                            modifier = Modifier.testTag("flight-discovery-count")
                                        ) { Text(strings.text(UiTextDiscovery.ACTION_STAY)) }
                                        OutlinedButton(
                                            enabled = !busy,
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            onClick = { run({ api.setFlightStayOverride(prompt.flightId, "TRANSIT") }, changed = true) },
                                            modifier = Modifier.testTag("flight-discovery-transit")
                                        ) { Text(strings.text(UiTextDiscovery.ACTION_TRANSIT)) }
                                    }
                                    if (DiscoveryPromptLogic.canRegisterVisit(prompt)) {
                                        DiscoveryVisitButton(
                                            enabled = !busy,
                                            onClick = { visitFor = prompt },
                                            label = strings.text(UiTextDiscovery.ACTION_VISITED),
                                            modifier = Modifier.testTag("flight-discovery-visited")
                                        )
                                    }
                                    val addAirportTrip = onAddAirportTrip
                                    if (DiscoveryPromptLogic.canAddAirportTrip(prompt) && addAirportTrip != null) {
                                        OutlinedButton(
                                            enabled = !busy,
                                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                            onClick = { addAirportTrip(DiscoveryPromptLogic.airportTripStops(prompt)) },
                                            modifier = Modifier.testTag("flight-discovery-add-airport-trip")
                                        ) { Text(strings.text(UiTextDiscovery.ACTION_ADD_AIRPORT_TRIP)) }
                                    }
                                }
                            }
                            val rowModifier = Modifier.fillMaxWidth().testTag("flight-discovery-${prompt.kind.lowercase()}")
                            if (wide) {
                                Row(rowModifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.weight(1f)) { message() }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.widthIn(max = 300.dp)) { actions() }
                                        TextButton(enabled = !busy, onClick = dismiss,
                                            modifier = Modifier.testTag("flight-discovery-dismiss"),
                                            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
                                        ) { Text(strings.text(UiTextDiscovery.ACTION_DISMISS)) }
                                    }
                                }
                            } else {
                                Column(rowModifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Row(verticalAlignment = Alignment.Top) {
                                        Column(Modifier.weight(1f)) { message() }
                                        IconButton(enabled = !busy, onClick = dismiss, modifier = Modifier.testTag("flight-discovery-dismiss")) {
                                            Icon(Icons.Default.Close, contentDescription = strings.text(UiTextDiscovery.ACTION_DISMISS),
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    actions()
                                }
                            }
                        }
                    }
                }
            }
        }
    }
    airportCard?.let { iata -> AirportChipDialog(iata, airports, strings) { airportCard = null } }
    sightCard?.let { sight ->
        val sightId = sight.sightId
        if (sightId != null) {
            SightChipDialog(sightId, sight.name, sightCardCategory, sight.unesco, travelApi, strings, onOpenEntity) { sightCard = null }
        }
    }
    visitFor?.let { prompt ->
        VisitSheet(
            prompt = prompt,
            strings = strings,
            onDismissRequest = { visitFor = null },
            onSave = { date -> api.registerDiscoveryVisit(DiscoveryPromptLogic.visitRequest(prompt, date)) },
            onSaved = {
                visitFor = null
                prompts = prompts.filterNot { it.sightId == prompt.sightId }
                notice = strings.text(UiTextDiscovery.VISIT_SAVED)
                onVisitChanged()
            }
        )
    }
}
