package io.tripventory.compose

import io.tripventory.compose.common.ErrorBanner
import io.tripventory.compose.common.UserFacingError
import io.tripventory.compose.common.userFacingError
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.toMutableStateList
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.explore.ManualCityEquivalent
import io.tripventory.compose.explore.ManualCityEquivalentChoice
import io.tripventory.compose.explore.ManualCityEquivalentControl
import io.tripventory.compose.explore.canConfirm
import io.tripventory.compose.explore.resolveManualCityEquivalent
import io.tripventory.compose.explore.selectedAttraction
import io.tripventory.shared.domain.CheckInDates
import io.tripventory.shared.api.CreateVisitRequestDto
import io.tripventory.shared.api.GpxPreviewDto
import io.tripventory.shared.api.HistoricalCityStopRequestDto
import io.tripventory.shared.api.HistoricalRoadTripRequestDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.telemetry.FunnelTelemetryController
import kotlinx.coroutines.launch
import kotlinx.coroutines.isActive
import kotlin.math.roundToInt

/** User-confirmed cities (in route order, consecutive repeats collapsed) and distinct landmark IDs from a GPX preview. */
internal data class GpxImportSelection(
    val cityStopIds: List<String>,
    val landmarkEntityIds: List<String>,
    val cityVisitTargets: List<String?> = List(cityStopIds.size) { null }
) {
    init { require(cityVisitTargets.size == cityStopIds.size) }
    val isEmpty: Boolean get() = cityStopIds.isEmpty() && landmarkEntityIds.isEmpty()
}

private data class GpxCityChoice(
    val cityId: String,
    val resolution: ManualCityEquivalent = ManualCityEquivalent.Loading,
    val justTown: Boolean = false,
    val attempt: Int = 0,
)

internal data class GpxImportSaveResult(
    val createdTripId: String?,
    val savedLandmarkCount: Int
)

internal fun buildGpxImportSelection(
    chosenCities: List<String?>,
    chosenLandmarks: Collection<String>,
    confirmedTargets: Map<Int, String> = emptyMap(),
): GpxImportSelection {
    val collapsedCities = chosenCities.mapIndexedNotNull { index, id ->
        id?.let { it to confirmedTargets[index] }
    }.fold(emptyList<Pair<String, String?>>()) { acc, stop ->
        if (acc.lastOrNull() == stop) acc else acc + stop
    }
    val creditedTargets = collapsedCities.mapNotNull { it.second }.toSet()
    return GpxImportSelection(collapsedCities.map { it.first },
        chosenLandmarks.distinct().filterNot { it in creditedTargets }, collapsedCities.map { it.second })
}

/**
 * Persists only the user-confirmed picks: cities become a historical road trip (undated, because GPX timestamps carry no
 * zone), and landmarks become user-confirmed attraction visit episodes (propagating to city/country at read time only).
 */
internal suspend fun saveGpxImportSelection(
    roadTripApi: RoadTripApi,
    travelDataApi: TravelDataApi,
    selection: GpxImportSelection,
    onConfirmedRecord: () -> Unit = {},
): GpxImportSaveResult {
    val tripId = if (selection.cityStopIds.isNotEmpty()) {
        roadTripApi.createHistorical(
            HistoricalRoadTripRequestDto(cityStops = selection.cityStopIds.mapIndexed { index, cityId ->
                HistoricalCityStopRequestDto(cityId, visitTargetId = selection.cityVisitTargets[index])
            })
        ).id.also { onConfirmedRecord() }
    } else null
    selection.landmarkEntityIds.forEach { landmarkId ->
        travelDataApi.createVisit(CreateVisitRequestDto(geoEntityId = landmarkId, precision = "UNKNOWN"))
        onConfirmedRecord()
    }
    return GpxImportSaveResult(createdTripId = tripId, savedLandmarkCount = selection.landmarkEntityIds.size)
}

/** Explicit dismissal ends the attempt without guessing whether an ambiguous response committed. */
internal fun dismissGpxPreview(controller: FunnelTelemetryController?, attempt: Long?, ambiguousCommit: Boolean) {
    if (attempt == null) return
    if (!ambiguousCommit) controller?.onImportPreviewAbandoned(attempt, explicitUserDismissal = true)
    controller?.forgetImportAttempt(attempt)
}

internal fun formatLandmarkDistance(distanceKm: Double, strings: UiStrings): String =
    if (distanceKm < 1.0) "${(distanceKm * 1000.0).roundToInt()} m" else "${strings.decimal(distanceKm, 1)} km"

/**
 * Pick a GPX file from the device, see which known cities (within 25 km) and landmarks (within 1 km) lie at its start, its
 * end and its long stays, and tap the ones that were really visited. Only tapped places are saved (the GPS points on their
 * own never imply a visit), and landmark visits propagate to city/country at read time only.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun RoadTripGpxImportPanel(
    api: RoadTripApi,
    travelDataApi: TravelDataApi,
    strings: UiStrings,
    onCreated: (tripId: String) -> Unit,
    onLandmarksSaved: () -> Unit = {},
    flightApi: FlightApi? = null,
    airports: Map<String, AirportSnapshotEntryDto> = emptyMap(),
    onOpenEntity: ((String) -> Unit)? = null,
    gpsAvailable: Boolean = true,
    accountNamespace: String = "",
    funnelTelemetry: FunnelTelemetryController? = null,
) {
    val scope = rememberCoroutineScope()
    var importAttempt by remember(funnelTelemetry, api, accountNamespace) { mutableStateOf<Long?>(null) }
    DisposableEffect(funnelTelemetry, api, accountNamespace) {
        onDispose { importAttempt?.let { funnelTelemetry?.forgetImportAttempt(it) } }
    }
    var fileName by remember(api, accountNamespace) { mutableStateOf<String?>(null) }
    var preview by remember(api, accountNamespace) { mutableStateOf<GpxPreviewDto?>(null) }
    var errorMessage by remember(api, accountNamespace) { mutableStateOf<String?>(null) }
    var serverError by remember(api, accountNamespace) { mutableStateOf<UserFacingError?>(null) }
    var statusMessage by remember(api, accountNamespace) { mutableStateOf<String?>(null) }
    var busy by remember(api, accountNamespace) { mutableStateOf(false) }
    var ambiguousCommit by remember(api, accountNamespace) { mutableStateOf(false) }
    // One slot per suggestion: the confirmed city id, or null while the user has not confirmed any.
    val chosenCities = remember(api, accountNamespace) { emptyList<String?>().toMutableStateList() }
    val chosenLandmarks = remember(api, accountNamespace) { emptyList<String>().toMutableStateList() }
    val choices = remember(api, accountNamespace) { mutableStateMapOf<Int, GpxCityChoice>() }
    val undated = remember { CheckInDates("UNKNOWN", null, null) }

    val openFile = rememberOpenTextFile(acceptExtensions = listOf("gpx", "xml")) { picked ->
        if (picked == null || !scope.isActive || busy) return@rememberOpenTextFile
        importAttempt?.let { funnelTelemetry?.forgetImportAttempt(it) }
        importAttempt = funnelTelemetry?.takeIf { it.isSendingActive }?.beginImportAttempt()
        val attempt = importAttempt
        ambiguousCommit = false
        preview = null // never attribute the previous staged result to a newly picked file
        fileName = picked.name
        errorMessage = null
        statusMessage = null
        busy = true
        scope.launch {
            runCatching { api.previewGpx(picked.content) }
                .onSuccess { result ->
                    preview = result
                    chosenCities.clear()
                    choices.clear()
                    chosenCities.addAll(result.suggestions.map { null })
                    chosenLandmarks.clear()
                }
                .onFailure {
                    preview = null
                    attempt?.let { funnelTelemetry?.forgetImportAttempt(it) }
                    if (importAttempt == attempt) importAttempt = null
                    serverError = null
                    errorMessage = strings.text(UiTextWorld.ROAD_GPX_ERROR)
                }
            busy = false
        }
    }

    Card(shape = RoundedCornerShape(16.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow), modifier = Modifier.fillMaxWidth().testTag("road-trip-gpx-import")) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(strings.text(UiTextWorld.ROAD_GPX_IMPORT_TITLE), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(strings.text(UiTextWorld.ROAD_GPX_IMPORT_HINT), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (roadTripWebRecordingUiState(gpsAvailable).importActionPrimary) {
                Button(
                    enabled = !busy,
                    onClick = openFile,
                    modifier = Modifier.testTag("road-trip-gpx-pick-file")
                ) { Text(strings.text(UiTextWorld.ROAD_GPX_CHOOSE_FILE)) }
            } else {
                OutlinedButton(
                    enabled = !busy,
                    onClick = openFile,
                    modifier = Modifier.testTag("road-trip-gpx-pick-file")
                ) { Text(strings.text(UiTextWorld.ROAD_GPX_CHOOSE_FILE)) }
            }
            fileName?.let { name ->
                Text(name, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.testTag("road-trip-gpx-file-name"))
            }

            preview?.let { result ->
                Text(strings.text(UiTextWorld.ROAD_GPX_POINTS, result.pointCount), style = MaterialTheme.typography.labelLarge, modifier = Modifier.testTag("road-trip-gpx-points"))
                result.warnings.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                Text(
                    strings.text(UiTextWorld.ROAD_GPX_PICK),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.onGloballyPositioned { coordinates ->
                        val reviewable = result.suggestions.any { it.candidateCities.isNotEmpty() || it.candidateLandmarks.isNotEmpty() }
                        if (preview === result && !coordinates.boundsInWindow().isEmpty && reviewable) {
                            importAttempt?.let { funnelTelemetry?.onImportPreviewShown(it, hasReviewableRows = true) }
                        }
                    }
                )
                result.suggestions.forEachIndexed { index, suggestion ->
                    val label = when (suggestion.kind) {
                        "START" -> strings.text(UiTextWorld.ROAD_GPX_START)
                        "END" -> strings.text(UiTextWorld.ROAD_GPX_END)
                        else -> strings.text(UiTextWorld.ROAD_GPX_DWELL, suggestion.dwellMinutes ?: 0)
                    }
                    Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    if (suggestion.candidateCities.isEmpty() && suggestion.candidateLandmarks.isEmpty()) {
                        Text(strings.text(UiTextWorld.ROAD_GPX_NO_CITY), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (suggestion.candidateCities.isNotEmpty()) {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestion.candidateCities.forEach { city ->
                                FilterChip(
                                    selected = chosenCities.getOrNull(index) == city.geoEntityId,
                                    enabled = !busy,
                                    onClick = {
                                        if (index < chosenCities.size) {
                                            val selected = if (chosenCities[index] == city.geoEntityId) null else city.geoEntityId
                                            chosenCities[index] = selected
                                            if (selected == null) choices.remove(index)
                                            else choices[index] = GpxCityChoice(selected)
                                        }
                                    },
                                    label = { Text("${city.name} · ${strings.decimal(city.distanceKm, 1)} km") },
                                    modifier = Modifier.testTag("road-trip-gpx-candidate-$index-${city.geoEntityId}")
                                )
                            }
                        }
                    }
                    val chosen = choices[index]
                    if (chosen != null) {
                        val city = suggestion.candidateCities.firstOrNull { it.geoEntityId == chosen.cityId }
                        if (city != null) {
                            LaunchedEffect(travelDataApi, accountNamespace, index, chosen.cityId, chosen.attempt, result) {
                                val resolved = resolveManualCityEquivalent(travelDataApi, chosen.cityId, "CITY")
                                choices[index]?.takeIf { it.cityId == chosen.cityId && it.attempt == chosen.attempt }?.let {
                                    choices[index] = it.copy(resolution = resolved)
                                }
                            }
                            ManualCityEquivalentControl(city.name, ManualCityEquivalentChoice(
                                resolution = chosen.resolution,
                                justTheTown = chosen.justTown,
                                attraction = chosen.resolution.selectedAttraction(chosen.justTown, undated),
                                ready = chosen.resolution.canConfirm(chosen.justTown),
                                historicalOnlyTown = false,
                                toggleTown = { choices[index] = chosen.copy(justTown = !chosen.justTown) },
                                retry = { choices[index] = chosen.copy(resolution = ManualCityEquivalent.Loading, attempt = chosen.attempt + 1) },
                            ), enabled = !busy, occurrenceSuffix = "-gpx-$index")
                        }
                    }
                    if (suggestion.candidateLandmarks.isNotEmpty()) {
                        Text(strings.text(UiTextWorld.ROAD_GPX_LANDMARKS), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            suggestion.candidateLandmarks.forEach { landmark ->
                                val selected = landmark.geoEntityId in chosenLandmarks
                                FilterChip(
                                    selected = selected,
                                    enabled = !busy,
                                    onClick = {
                                        if (selected) chosenLandmarks.remove(landmark.geoEntityId)
                                        else chosenLandmarks.add(landmark.geoEntityId)
                                    },
                                    label = { Text("${landmark.name} · ${formatLandmarkDistance(landmark.distanceKm, strings)}") },
                                    modifier = Modifier.testTag("road-trip-gpx-landmark-$index-${landmark.geoEntityId}")
                                )
                            }
                        }
                    }
                }
                flightApi?.let { api ->
                    val candidateIds = DiscoveryPromptLogic.gpxDiscoverySourceIds(result)
                    if (candidateIds.isNotEmpty()) {
                        FlightDiscoveryPrompts(
                            flightId = candidateIds.sorted().joinToString("|"),
                            api = api,
                            strings = strings,
                            airports = airports,
                            travelApi = travelDataApi,
                            onOpenEntity = onOpenEntity,
                            stayRevision = 0,
                            onFlightChanged = {},
                            onVisitChanged = onLandmarksSaved,
                            sourceKey = candidateIds.sorted().joinToString("|"),
                            selectPrompts = { prompts -> DiscoveryPromptLogic.forGpxCandidates(prompts, candidateIds) },
                            cardTag = "road-trip-gpx-discovery-prompts"
                        )
                    }
                }
                Button(
                    enabled = !busy && chosenCities.withIndex().all { (index, city) ->
                        city == null || choices[index]?.let { it.cityId == city && it.resolution.canConfirm(it.justTown) } == true
                    },
                    onClick = {
                        val targets = choices.mapValues { (_, choice) ->
                            choice.resolution.selectedAttraction(choice.justTown, undated)?.id ?: choice.cityId
                        }
                        val selection = buildGpxImportSelection(chosenCities, chosenLandmarks, targets)
                        if (selection.isEmpty) {
                            errorMessage = strings.text(UiTextWorld.ROAD_GPX_NEED_CITY)
                            return@Button
                        }
                        busy = true
                        errorMessage = null
                        statusMessage = null
                        val attempt = importAttempt
                        scope.launch {
                            runCatching {
                                saveGpxImportSelection(api, travelDataApi, selection) {
                                    // Count the first newly committed record, including partial success.
                                    attempt?.let { funnelTelemetry?.onImportCommitSucceeded(it, 1, confirmedActualTravelRecords = 1) }
                                }
                            }
                                .onSuccess { saved ->
                                    if (saved.savedLandmarkCount > 0) onLandmarksSaved()
                                    if (saved.createdTripId != null) {
                                        onCreated(saved.createdTripId)
                                    } else {
                                        preview = null
                                        chosenCities.clear()
                                        choices.clear()
                                        chosenLandmarks.clear()
                                        statusMessage = strings.text(UiTextWorld.ROAD_GPX_LANDMARKS_SAVED, saved.savedLandmarkCount)
                                    }
                                }
                                .onFailure { failure ->
                                    // A timeout may have committed even without an acknowledgement. Do not count it as abandonment.
                                    ambiguousCommit = true
                                    userFacingError(failure, strings.text(UiTextWorld.ROAD_GPX_ERROR)).let { serverError = it; errorMessage = it.message }
                                }
                            busy = false
                        }
                    },
                    modifier = Modifier.testTag("road-trip-gpx-create")
                ) { Text(strings.text(UiTextWorld.ROAD_GPX_CREATE)) }
                TextButton(enabled = !busy, onClick = {
                    dismissGpxPreview(funnelTelemetry, importAttempt, ambiguousCommit)
                    importAttempt = null
                    preview = null
                    fileName = null
                    chosenCities.clear()
                    choices.clear()
                    chosenLandmarks.clear()
                    statusMessage = null
                    errorMessage = null
                    serverError = null
                    ambiguousCommit = false
                }, modifier = Modifier.testTag("road-trip-gpx-cancel")) { Text(strings.text("common.cancel")) }
            }
            statusMessage?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.testTag("road-trip-gpx-status")) }
            errorMessage?.let { message ->
                val withCode = serverError?.takeIf { it.message == message && it.supportCode != null }
                if (withCode != null) ErrorBanner(withCode)
                else Text(message, color = MaterialTheme.colorScheme.error, modifier = Modifier.testTag("road-trip-gpx-message"))
            }
        }
    }
}
