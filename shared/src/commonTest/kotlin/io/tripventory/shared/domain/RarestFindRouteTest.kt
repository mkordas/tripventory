package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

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
}
