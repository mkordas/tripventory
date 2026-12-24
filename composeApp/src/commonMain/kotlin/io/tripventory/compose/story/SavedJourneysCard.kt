package io.tripventory.compose.story

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripFlagRow
import io.tripventory.compose.TripventorySemanticColors
import io.tripventory.shared.api.SavedJourneyDto

/**
 * Editorial list of saved Travel Story journeys shown inside Trips (`ROAD_TRIPS`).
 * Renders nothing when the account has no saved journeys yet.
 */
@Composable
internal fun SavedJourneysCard(
    api: StoryApi,
    onOpenJourney: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalUiStrings.current
    val scheme = MaterialTheme.colorScheme
    var journeys by remember(api) { mutableStateOf<List<SavedJourneyDto>>(emptyList()) }

    LaunchedEffect(api) {
        runCatching { api.listJourneys() }.onSuccess { journeys = it }
    }

    if (journeys.isEmpty()) return

    Column(
        modifier = modifier.fillMaxWidth().testTag("saved-journeys-section"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = strings.text(UiTextStory.JOURNEY_TITLE),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onBackground,
            modifier = Modifier.semantics { heading() }
        )
        journeys.forEach { journey ->
            Surface(
                onClick = { onOpenJourney(journey.id) },
                shape = RoundedCornerShape(18.dp),
                color = scheme.surface,
                border = BorderStroke(1.dp, scheme.outlineVariant),
                modifier = Modifier.fillMaxWidth().testTag("saved-journey-${journey.id}")
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = journey.title,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface
                        )
                        val period = formatStoryPeriod(journey.time, strings)
                        val sortedFlags = journey.countryFlags.filter { it.isNotBlank() }.distinct().sorted()
                        if (sortedFlags.isNotEmpty() || period.isNotBlank()) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (sortedFlags.isNotEmpty()) TripFlagRow(sortedFlags, emojiSize = 15.sp)
                                if (period.isNotBlank()) {
                                    Text(period, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant)
                                }
                            }
                        }
                        if (journey.orderMode == "UNORDERED" && journey.members.size > 1) {
                            Text(
                                text = strings.text(UiTextStory.REVIEW_UNORDERED_NOTE),
                                style = MaterialTheme.typography.labelSmall,
                                color = TripventorySemanticColors.warning
                            )
                        }
                    }
                    Text(
                        text = "${journey.members.size}",
                        style = MaterialTheme.typography.labelLarge,
                        color = scheme.primary
                    )
                }
            }
        }
    }
}
