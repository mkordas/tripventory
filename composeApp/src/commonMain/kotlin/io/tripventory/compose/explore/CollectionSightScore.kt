package io.tripventory.compose.explore

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.SightScore

/** Join reviewed, active attraction scores once, by the unmodified snapshot identity. */
internal fun collectionSightScores(entries: List<PlaceSnapshotEntryDto>): Map<String, SightScore> =
    buildMap {
        for (entry in entries) {
            if (entry.entityType == "ATTRACTION" && entry.lifecycleStatus == "ACTIVE") {
                entry.explore?.takeIf { it.cataloguePublished && !it.aliasConflict }?.publishedScore?.score
                    ?.let { put(entry.geoEntityId, it) }
            }
        }
    }

@Composable
internal fun CollectionSightScore(score: SightScore) {
    val strings = LocalUiStrings.current
    Text(
        "${strings.text(UiTextWorld.SIGHT_SCORE_TITLE)}\u00A0·\u00A0${score.display(strings)}",
        modifier = Modifier.testTag("collection-sight-score"),
        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
