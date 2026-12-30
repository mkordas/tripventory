package io.tripventory.compose.explore.lens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import io.tripventory.compose.LocalUiStrings
import io.tripventory.compose.TripventoryIcons
import io.tripventory.compose.UiTextWorld
import io.tripventory.compose.explore.ExplorePill
import io.tripventory.compose.explore.ExploreToolButton
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter

internal fun uncollectedPlaceIds(
    index: ExploreIndex?,
    filter: ExploreFilter,
    state: ExploreState?,
): List<String> {
    if (index == null || state == null) return emptyList()
    return index
        .query(ExploreQuery(bounds = null, filter = filter.copy(status = ExploreStatusFilter.NOT_BEEN)), state)
        .ids
}

internal fun surpriseMePlaceId(
    candidates: List<String>,
    seed: Int,
    recentIds: List<String>,
): String? {
    if (candidates.isEmpty()) return null
    val avoided = recentIds.takeLast(SURPRISE_HISTORY_SIZE)
    val pool = candidates.filterNot { it in avoided }
    val fallbackPool = if (pool.isEmpty()) {
        candidates.filterNot { it == avoided.lastOrNull() }
    } else {
        pool
    }
    val poolToUse = fallbackPool.ifEmpty { candidates }
    val offset = ((seed % poolToUse.size) + poolToUse.size) % poolToUse.size
    return poolToUse[offset]
}

private const val SURPRISE_HISTORY_SIZE = 10

@Composable
internal fun SurpriseMe(
    candidateIds: List<String>,
    seed: Int,
    onSelectPlace: (String) -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val strings = LocalUiStrings.current
    val recentIds = remember { mutableStateListOf<String>() }

    val label = strings.text(UiTextWorld.EXPLORE_LENS_SURPRISE)
    val surprise: () -> Unit = {
        val selection = surpriseMePlaceId(candidateIds, seed, recentIds)
        if (selection != null) {
            if (recentIds.size >= SURPRISE_HISTORY_SIZE) {
                repeat(recentIds.size - SURPRISE_HISTORY_SIZE + 1) { recentIds.removeAt(0) }
            }
            recentIds.add(selection)
            onSelectPlace(selection)
        }
    }
    val tagged = modifier.testTag("explore-lens-surprise")
    // An action, not a mode: it never stays highlighted after picking a place.
    if (compact) {
        ExploreToolButton(TripventoryIcons.Shuffle, label, selected = false, onClick = surprise,
            enabled = candidateIds.isNotEmpty(), modifier = tagged)
    } else {
        ExplorePill(label, selected = false, onClick = surprise,
            enabled = candidateIds.isNotEmpty(), icon = TripventoryIcons.Shuffle, modifier = tagged)
    }
}
