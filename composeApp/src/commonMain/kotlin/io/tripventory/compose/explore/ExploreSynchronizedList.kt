package io.tripventory.compose.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import io.tripventory.compose.explore.lens.DreamMapLens

@Composable
internal fun ExploreSynchronizedList(
    uiState: ExploreUiState,
    viewModel: ExploreViewModel,
    onOpenEntity: (String) -> Unit,
    onRetryCatalogue: () -> Unit,
    onClearFilters: () -> Unit,
    modifier: Modifier = Modifier,
    paired: Boolean = false,
    phoneRows: Boolean = false,
) {
    if (uiState.dreamMapActive) {
        DreamMapLens(
            uiState = uiState,
            origin = viewModel.camera.center,
            onOpenPlace = onOpenEntity,
            onRetryCatalogue = onRetryCatalogue,
            modifier = modifier,
        )
    } else {
        // A new semantic query has a different result set and starts its own list.
        // Keep the existing lazy list during camera-only moves, but do not retain
        // its subcomposition or scroll anchor across filter/sort changes.
        key(uiState.query.filter, uiState.query.sort) {
            ExplorePlaceList(
                paired = paired,
                phoneRows = phoneRows,
                uiState = uiState,
                onSelectAndCenter = viewModel::selectPlaceAndCenter,
                onOpenPlace = onOpenEntity,
                onRetryCatalogue = onRetryCatalogue,
                onDismissOverlap = viewModel::dismissOverlap,
                onClearFilters = onClearFilters,
                onSearchEverywhere = viewModel::searchEverywhere,
                modifier = modifier,
            )
        }
    }
}
