package io.tripventory.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import io.tripventory.shared.api.RoadTripDto

internal data class SavedTripList(val trips: List<RoadTripDto>, val groups: List<TripYearGroup>)

/** Editing controls and delete-undo banners do not change the grouping of saved rows. */
@Composable
internal fun rememberSavedTripList(trips: List<RoadTripDto>, editingTripId: String?, sort: TripSort): SavedTripList =
    remember(trips, editingTripId, sort) {
        val listed = if (editingTripId == null) trips else trips.filter { it.id != editingTripId }
        SavedTripList(listed, groupTrips(listed, sort))
    }
