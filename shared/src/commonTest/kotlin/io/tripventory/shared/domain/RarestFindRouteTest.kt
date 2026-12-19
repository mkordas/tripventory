package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RarestFindRouteTest {
    @Test
    fun overviewOriginSurvivesHistoryAndRefreshWithoutChangingOrdinaryExploreLinks() {
        val root = "12345678-1234-1234-1234-123456789abc"
        val child = "12345678-1234-1234-1234-123456789def"
        val rootCard = AppRoute.EntityCard(root, root)
        val childCard = AppRoute.EntityCard(child, root)
        listOf(rootCard, childCard, AppRoute.EntityCard(child), AppRoute.Overview).forEach {
            assertEquals(it, AppRoutes.parse(AppRoutes.toHash(it)))
        }
        assertEquals(AppRoute.EntityCard(child), AppRoutes.parse("#/explore/$child?overviewRoot=invalid"))
    }
    @Test
    fun editorialSubjectsHaveStableExploreLinksButAreNotFlightSources() {
        for (id in listOf("sight:technik-museum-sinsheim", "unesco:404", "curated:colosseum")) {
            val card = AppRoute.EntityCard(id)
            assertEquals(card, AppRoutes.parse(AppRoutes.toHash(card)))
            assertEquals(card, AppRoutes.parse("#/explore/$id?from=flight-records"))
            assertNull(AppRoutes.flightRecordSource(id))
        }
        assertEquals(AppRoute.Explore(), AppRoutes.parse("#/explore/sight:what/extra"))
    }
}
