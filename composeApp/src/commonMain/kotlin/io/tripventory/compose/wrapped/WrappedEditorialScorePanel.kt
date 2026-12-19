package io.tripventory.compose.wrapped

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.UiTextWrapped
import io.tripventory.compose.cancellableRunCatching
import io.tripventory.shared.domain.wrapped.WrappedPlace
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import kotlinx.coroutines.withTimeoutOrNull

/** Private Studio chrome, deliberately outside WrappedInput, render models and export/share. */
@Composable
internal fun WrappedEditorialScorePanel(
    places: List<WrappedPlace>,
    year: Int,
    catalogue: PlaceOfflineCatalogue,
) {
    val strings = LocalUiStrings.current
    val ids = remember(places, year) { selectedEditorialVisitIds(places, year) }
    val state = remember(ids, catalogue) { mutableStateOf<WrappedEditorialScore?>(null) }
    // Wrapped can open before the offline catalogue finishes hydrating. A verified
    // snapshot replacement must update this private, on-screen projection.
    val snapshotRevision by catalogue.snapshotUpdates.collectAsState()
    LaunchedEffect(catalogue, ids.isNotEmpty()) {
        if (ids.isNotEmpty()) withTimeoutOrNull(8_000L) { catalogue.ensureAvailable() }
    }
    LaunchedEffect(state, snapshotRevision) {
        if (ids.isEmpty()) return@LaunchedEffect
        val scores = cancellableRunCatching {
            catalogue.findByIds(ids).mapNotNull { row ->
                val metadata = row.explore
                if (row.entityType != "ATTRACTION" || row.lifecycleStatus != "ACTIVE" ||
                    metadata == null || !metadata.cataloguePublished || metadata.aliasConflict
                ) null else metadata.publishedScore?.score?.let { row.geoEntityId to it }
            }.toMap()
        }.getOrNull() ?: return@LaunchedEffect
        state.value = wrappedEditorialScore(ids, scores)
    }
    val summary = state.value ?: return
    Column(Modifier.testTag("wrapped-private-editorial-score"), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            strings.text(UiTextWrapped.EDITORIAL_SCORE_AVERAGE, strings.decimal(summary.averageTenths / 10.0, 1)),
            style = MaterialTheme.typography.titleSmall,
        )
        Text(
            strings.text(UiTextWorld.SIGHT_SCORE_COVERAGE, strings.integer(summary.ratedCount.toLong()),
                strings.integer(summary.visitedCount.toLong())),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
