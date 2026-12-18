package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class FlightRecordRouteTest {
    @Test
    fun canonicalSourceRetainsFlightsOriginAcrossHistoryOrRefresh() {
        val id = "12345678-1234-1234-1234-123456789abc"
        val route = AppRoute.EntityCard(id, fromFlightRecords = true)
        assertEquals(route, AppRoutes.flightRecordSource(id.uppercase()))
        assertEquals(route, AppRoutes.parse(AppRoutes.toHash(route)))
        assertEquals(AppRoute.EntityCard(id), AppRoutes.parse("#/explore/$id"))
        assertEquals(AppRoute.EntityCard(id, id), AppRoutes.parse("#/explore/$id?overviewRoot=$id&from=flight-records"))
    }

    @Test
    fun unresolvedSourceDoesNotLeadToAnEntityCard() {
        listOf(null, "", "KRK", "mont-blanc", "12345678-1234-1234-1234-123456789abg")
            .forEach { assertNull(AppRoutes.flightRecordSource(it)) }
    }
}
