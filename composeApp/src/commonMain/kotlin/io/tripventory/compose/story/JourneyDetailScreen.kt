package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.SavedJourneyDto
import io.tripventory.shared.api.StoryTimeDto

/**
 * Redesigned destination-led Saved Journey Detail screen (`AppRoute.JourneyDetail`, §5, §6, §9, §11).
 * - Dark-atlas [StoryDestinationHero] with canonical [PlaceArt] (confirmed emerald accent).
 * - Genuine interactive [StoryJourneyMap]: independent pins ONLY for `UNORDERED` (zero lines/numbers),
 *   cluster + outbound/return arcs for `PARTIAL`, numbered path ONLY for `ORDERED`.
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
    onUpdateJourney: (
        journeyId: String,
        rowVersion: Long,
        title: String,
        orderMode: String,
        time: StoryTimeDto,
        originLabel: String?,
        originCleared: Boolean,
        notes: String?
    ) -> Unit,
    onDeleteGroupOnly: (String) -> Unit,
    onDeleteWithCreated: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showDeleteDialog by remember { mutableStateOf(false) }
    var editing by remember(journey?.id) { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth().padding(bottom = 28.dp).testTag("journey-detail-screen"),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        TextButton(
            onClick = { focus.clearFocus(force = true); onBack() },
            modifier = Modifier.heightIn(min = 48.dp)
        ) { Text("← ${strings.text(UiTextStory.JOURNEY_TITLE)}") }

        if (journey == null) {
            Text(
                text = errorMessage ?: strings.text(UiTextStory.JOURNEY_NOT_FOUND),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            return@Column
        }

        val visitMembers = journey.members.filter { it.memberKind == "VISIT" }
        val flightMembers = journey.members.filter { it.memberKind == "FLIGHT" }
        val lead = visitMembers.firstOrNull()
        val pins = visitMembers.filter { it.latitude != null && it.longitude != null }.map {
            StoryMapPin(it.memberId, it.displayName, it.latitude!!, it.longitude!!, it.orderRank)
        }

        StoryDestinationHero(
            title = journey.title,
            time = journey.time,
            orderMode = journey.orderMode,
            flags = journey.countryFlags,
            originLabel = journey.originLabel,
            originSource = journey.originSource,
            originReason = journey.originReason,
            returnLabel = journey.returnLabel,
            confirmed = true,
            leadArtKey = lead?.artSlug,
            leadCategory = storyArtCategoryFor(lead?.entityType, null, lead?.displayName),
            stopsCount = visitMembers.size,
            flightsCount = flightMembers.size,
            trailingAction = {
                TextButton(
                    onClick = { editing = !editing },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("journey-edit-btn")
                ) {
                    Text(strings.text(UiTextStory.REVIEW_EDIT), color = StoryPalette.BrandBlue)
                }
            }
        )

        if (editing) {
            InlineJourneyEditor(
                initialTitle = journey.title,
                initialOrderMode = journey.orderMode,
                initialTime = journey.time,
                initialOriginLabel = journey.originLabel,
                initialNotes = journey.notes,
                initialLegs = journey.legs,
                onApply = { t, om, tm, orig, cleared, n, _ ->
                    onUpdateJourney(journey.id, journey.rowVersion, t, om, tm, orig, cleared, n)
                    editing = false
                },
                onCancel = { editing = false }
            )
        }

        // Honest uncertainty notice
        if (journey.orderMode == "UNORDERED" || journey.orderMode == "PARTIAL") {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.WarningContainer,
                border = BorderStroke(1.dp, StoryPalette.Warning.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth().testTag("journey-uncertainty-banner")
            ) {
                Text(
                    text = if (journey.orderMode == "UNORDERED") strings.text(UiTextStory.REVIEW_UNORDERED_NOTE)
                    else strings.text(UiTextStory.REVIEW_PARTIAL_NOTE),
                    style = MaterialTheme.typography.bodyMedium,
                    color = StoryPalette.Warning,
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
                originCoord = approximateCountryCenter(journey.originLabel),
                returnCoord = approximateCountryCenter(journey.returnLabel),
                mapHeightDp = 248
            )
        }

        if (journey.orderMode == "PARTIAL") {
            PartialOrderDiagram(
                legs = journey.legs,
                stopNames = visitMembers.map { it.displayName },
                hasAdditionalStops = false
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
                color = MaterialTheme.colorScheme.onBackground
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
                color = MaterialTheme.colorScheme.onBackground
            )
            flightMembers.forEach { f ->
                Surface(shape = RoundedCornerShape(16.dp), color = StoryPalette.Surface, modifier = Modifier.fillMaxWidth()) {
                    Text(f.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                }
            }
        }

        if (!journey.notes.isNullOrBlank()) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = StoryPalette.Surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = journey.notes!!,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(14.dp)
                )
            }
        }

        if (errorMessage != null) {
            Text(errorMessage, style = MaterialTheme.typography.bodySmall, color = StoryPalette.Warning)
        }

        OutlinedButton(
            onClick = { focus.clearFocus(force = true); showDeleteDialog = true },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("journey-delete-btn")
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
                TextButton(onClick = { showDeleteDialog = false }) { Text(strings.text(UiTextStory.INPUT_CANCEL)) }
            }
        )
    }
}
