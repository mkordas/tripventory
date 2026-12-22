package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.shared.api.SavedJourneyDto

/**
 * Destination-led detail screen for saved Travel Story journeys (`AppRoute.JourneyDetail`, §5, §9, §11).
 *
 * - Never fabricates order numbers or connecting lines when `orderMode == "UNORDERED"`.
 * - Clearly explains what is uncertain in plain language.
 * - Soft-delete dialog cleanly separates removing the grouping vs deleting newly created activities
 *   (pre-existing referenced activities are never removed).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun JourneyDetailScreen(
    journey: SavedJourneyDto?,
    errorMessage: String?,
    onBack: () -> Unit,
    onDeleteGroupOnly: (String) -> Unit,
    onDeleteWithCreated: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val focus = LocalFocusManager.current
    var showDeleteDialog by remember { mutableStateOf(false) }

    Column(
        modifier = modifier.fillMaxWidth().testTag("journey-detail-screen"),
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

        val period = formatStoryPeriod(journey.time)
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = StoryPalette.Surface,
            border = BorderStroke(1.dp, StoryPalette.SubtleBorder),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = journey.title,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground
                )
                Text(
                    text = listOfNotNull(journey.countryFlags.joinToString(" ").ifBlank { null }, period.ifBlank { null }).joinToString(" · "),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (journey.originLabel != null) {
                    Text(
                        text = "${journey.originLabel}" + if (journey.originReason != null) " (${journey.originReason})" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (journey.originSource in setOf("INFERRED_BASE", "SAVED_BASE")) StoryPalette.Warning else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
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

        if (journey.legs.isNotEmpty()) {
            Text(strings.text(UiTextStory.JOURNEY_TRANSPORT), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                journey.legs.forEach { leg ->
                    Surface(shape = RoundedCornerShape(12.dp), color = StoryPalette.SurfaceHigh) {
                        Text(
                            text = leg.travelMode.lowercase().replaceFirstChar(Char::uppercase),
                            style = MaterialTheme.typography.labelLarge,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        val visitMembers = journey.members.filter { it.memberKind == "VISIT" }
        if (visitMembers.isNotEmpty()) {
            Text(strings.text(UiTextStory.JOURNEY_PLACES), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            visitMembers.forEach { member ->
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = StoryPalette.Surface,
                    modifier = Modifier.fillMaxWidth().testTag("journey-member-${member.memberId}")
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // Show rank badge ONLY when order is genuinely ORDERED; never invent numbers for UNORDERED!
                        Surface(shape = RoundedCornerShape(10.dp), color = StoryPalette.SurfaceHigh, modifier = Modifier.size(38.dp)) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (journey.orderMode == "ORDERED" && member.orderRank != null) "${member.orderRank}"
                                    else member.flagEmoji ?: "·",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(member.displayName, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                            val meta = listOfNotNull(member.countryName, formatStoryPeriod(member.time).ifBlank { null }).joinToString(" · ")
                            if (meta.isNotBlank()) {
                                Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }

        val flightMembers = journey.members.filter { it.memberKind == "FLIGHT" }
        if (flightMembers.isNotEmpty()) {
            Text(strings.text(UiTextStory.JOURNEY_FLIGHTS), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            flightMembers.forEach { f ->
                Surface(shape = RoundedCornerShape(16.dp), color = StoryPalette.Surface, modifier = Modifier.fillMaxWidth()) {
                    Text(f.displayName, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(14.dp))
                }
            }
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
