package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class LogbookRouteTest {
    @Test
    fun `logbook route round trips and plain trips stay unchanged`() {
        assertEquals("#/trips?view=logbook", AppRoutes.toHash(AppRoute.Logbook))
        assertEquals(AppRoute.Logbook, AppRoutes.parse("#/trips?view=logbook"))
        assertEquals(AppRoute.RoadTrips, AppRoutes.parse("#/trips"))
        assertEquals(AppRoute.RoadTrips, AppRoutes.parse("#/trips?view=other"))
        assertEquals(AppRoute.RoadTripDetail("abcd-1234"), AppRoutes.parse("#/trips/abcd-1234?view=logbook"))
    }
}
