package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.compose.UiText
import io.tripventory.compose.UiTextQuickCapture
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.domain.GeoCoordinate

/**
 * Destination-led Saved Journey Detail screen (`AppRoute.JourneyDetail`, §5, §6, §9, §11).
 * - Dark-atlas [StoryDestinationHero] with canonical [PlaceArt] (confirmed emerald accent).
 * - Genuine interactive [StoryJourneyMap] using canonical DTO coordinates (zero hardcoded lookups).
 * - Distinct multimodal transport stages ([MultimodalTransportStages]) & [PartialOrderDiagram].
 * - Interactive [SavedPlacesGrid] tapping directly into `AppRoute.EntityCard`.
 * - Inline [InlineJourneyEditor] persisted to PostgreSQL via `PUT /api/v1/journeys/{id}`.
 * - Soft-delete dialog cleanly separates removing grouping vs deleting journey-created activities.
 */
@Composable
internal fun JourneyDetailScreen(
    journey: SavedJourneyDto?,
    errorMessage: String?,
    onBack: () -> Unit,
    onOpenEntity: (String) -> Unit,
    onUpdateJourney: (journeyId: String, rowVersion: Long, payload: JourneyEditPayload) -> Unit,
    onDeleteGroupOnly: (String) -> Unit,
    onDeleteWithCreated: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    var showDeleteDialog by remember { mutableStateOf(false) }
    var editing by remember(journey?.id) { mutableStateOf(false) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp)
            .testTag("journey-detail-screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            IconButton(
                onClick = { focus.clearFocus(force = true); onBack() },
                modifier = Modifier.size(48.dp).testTag("journey-back-button")
            ) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = strings.text(UiTextQuickCapture.BACK),
                    tint = scheme.onBackground
                )
            }
            Text(
                text = strings.text(UiTextStory.JOURNEY_TITLE),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground,
                modifier = Modifier.weight(1f).semantics { heading() }
            )
            if (journey != null) {
                TextButton(
                    onClick = { focus.clearFocus(force = true); editing = !editing },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("journey-edit-btn")
                ) {
                    Text(strings.text(UiTextStory.REVIEW_EDIT), color = scheme.primary)
                }
            }
        }

        if (journey == null) {
            Text(
                text = errorMessage ?: strings.text(UiTextStory.JOURNEY_NOT_FOUND),
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            return@Column
        }

        val visitMembers = journey.members.filter { it.memberKind == "VISIT" }
        val flightMembers = journey.members.filter { it.memberKind == "FLIGHT" }
        val lead = visitMembers.firstOrNull()
        val pins = visitMembers.filter { it.latitude != null && it.longitude != null }.map {
            StoryMapPin(it.memberId, it.displayName, it.latitude!!, it.longitude!!, it.orderRank)
        }
        val originCoord = if (journey.originLatitude != null && journey.originLongitude != null) {
            GeoCoordinate(journey.originLatitude!!, journey.originLongitude!!)
        } else null
        val returnCoord = if (journey.returnLatitude != null && journey.returnLongitude != null) {
            GeoCoordinate(journey.returnLatitude!!, journey.returnLongitude!!)
        } else null

        StoryDestinationHero(
            title = journey.title,
            time = journey.time,
            orderMode = journey.orderMode,
            flags = journey.countryFlags.filter { it.isNotBlank() }.distinct().sorted(),
            originLabel = journey.originLabel,
            originSource = journey.originSource,
            originReason = journey.originReason,
            returnLabel = journey.returnLabel,
            confirmed = true,
            leadArtKey = lead?.artSlug,
            leadCategory = storyArtCategoryFor(lead?.entityType, null, lead?.displayName),
            stopsCount = visitMembers.size,
            flightsCount = flightMembers.size,
            showChronologyHint = false
        )

        if (editing) {
            InlineJourneyEditor(
                initialTitle = journey.title,
                initialOrderMode = journey.orderMode,
                initialTime = journey.time,
                initialOriginLabel = journey.originLabel,
                initialReturnLabel = journey.returnLabel,
                initialNotes = journey.notes,
                initialLegs = journey.legs,
                hasFlights = flightMembers.isNotEmpty(),
                orderedVisits = visitMembers
                    .sortedBy { it.orderRank ?: Int.MAX_VALUE }
                    .map { it.memberId to it.displayName },
                onApply = { payload ->
                    onUpdateJourney(journey.id, journey.rowVersion, payload)
                    editing = false
                },
                onCancel = { editing = false }
            )
        }

        // Honest uncertainty notice
        if (journey.orderMode == "UNORDERED" || journey.orderMode == "PARTIAL") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = TripventorySemanticColors.warningContainer,
                border = BorderStroke(1.dp, TripventorySemanticColors.warning.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("journey-uncertainty-banner")
            ) {
                Text(
                    text = if (journey.orderMode == "UNORDERED") strings.text(UiTextStory.REVIEW_UNORDERED_NOTE)
                    else strings.text(UiTextStory.REVIEW_PARTIAL_NOTE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TripventorySemanticColors.onWarningContainer,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (pins.isNotEmpty()) {
            StoryJourneyMap(
                pins = pins,
                legs = journey.legs,
                orderMode = journey.orderMode,
                confirmed = true,
                originCoord = originCoord,
                returnCoord = returnCoord,
                mapHeightDp = 248
            )
        }

        if (journey.orderMode == "PARTIAL") {
            PartialOrderDiagram(
                legs = journey.legs,
                stopNames = visitMembers.map { it.displayName },
                hasAdditionalStops = false,
                originLabel = journey.originLabel,
                returnLabel = journey.returnLabel
            )
        }

        MultimodalTransportStages(
            legs = journey.legs,
            journeyOriginLabel = journey.originLabel,
            journeyReturnLabel = journey.returnLabel
        )

        if (visitMembers.isNotEmpty()) {
            Text(
                strings.text(UiTextStory.JOURNEY_PLACES),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            SavedPlacesGrid(
                members = visitMembers,
                orderMode = journey.orderMode,
                onOpenPlace = onOpenEntity
            )
        }

        if (flightMembers.isNotEmpty()) {
            Text(
                strings.text(UiTextStory.JOURNEY_FLIGHTS),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onBackground,
                modifier = Modifier.semantics { heading() }
            )
            flightMembers.forEach { f ->
                Surface(shape = RoundedCornerShape(16.dp), color = scheme.surface, modifier = Modifier.fillMaxWidth()) {
                    Text(f.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                }
            }
        }

        if (!journey.notes.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = scheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = journey.notes!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (errorMessage != null) {
            Text(
                errorMessage,
                style = MaterialTheme.typography.bodySmall,
                color = TripventorySemanticColors.warning,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Assertive }
            )
        }

        OutlinedButton(
            onClick = { focus.clearFocus(force = true); showDeleteDialog = true },
            modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp).testTag("journey-delete-btn")
        ) { Text(strings.text(UiTextStory.REVIEW_REMOVE)) }
    }

    if (showDeleteDialog && journey != null) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text(journey.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            showDeleteDialog = false
                            onDeleteGroupOnly(journey.id)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journey-delete-group-only")
                    ) { Text(strings.text(UiTextStory.JOURNEY_DELETE_GROUP)) }
                    OutlinedButton(
                        onClick = {
                            focus.clearFocus(force = true)
                            showDeleteDialog = false
                            onDeleteWithCreated(journey.id)
                        },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journey-delete-with-created")
                    ) { Text(strings.text(UiTextStory.JOURNEY_DELETE_ALL)) }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDeleteDialog = false }) { Text(strings.text(UiText.COMMON_CANCEL)) }
            }
        )
    }
}
