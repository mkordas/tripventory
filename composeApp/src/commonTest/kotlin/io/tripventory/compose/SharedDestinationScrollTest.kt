package io.tripventory.compose

import io.tripventory.shared.domain.AppRoute
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SharedDestinationScrollTest {
    @Test
    fun changesBetweenExploreSurfacesResetBothWays() {
        val map = AppRoute.Explore()
        val collections = AppRoute.Explore("collections")
        val album = AppRoute.StampAlbum()
        val card = AppRoute.EntityCard("test-id")
        for ((from, to) in listOf(map to collections, collections to map, map to album,
            album to collections, collections to card, card to map)) {
            assertTrue(shouldResetSharedDestinationScroll(from, to), "$from -> $to")
        }
    }

    @Test
    fun unchangedRoutesAndOtherDestinationsKeepTheirOwnScroll() {
        assertFalse(shouldResetSharedDestinationScroll(AppRoute.Explore(), AppRoute.Explore()))
        assertFalse(shouldResetSharedDestinationScroll(AppRoute.Explore(), AppRoute.Flights))
        assertFalse(shouldResetSharedDestinationScroll(AppRoute.Overview, AppRoute.Explore("collections")))
        assertFalse(shouldResetSharedDestinationScroll(AppRoute.Flights, AppRoute.FlightDetail("test-id")))
    }
}
