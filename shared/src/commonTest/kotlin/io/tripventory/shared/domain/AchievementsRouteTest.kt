package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class AchievementsRouteTest {
    @Test
    fun `achievements route round trips`() {
        assertEquals("#/achievements", AppRoutes.toHash(AppRoute.Achievements))
        assertEquals(AppRoute.Achievements, AppRoutes.parse("#/achievements"))
        assertEquals(AppRoute.Achievements, AppRoutes.parse("#/Achievements/anything"))
    }

    @Test
    fun `wrapped journey route round trips and rejects bad ranges`() {
        val route = AppRoute.WrappedJourney("2025-05-01", "2025-05-05")
        assertEquals("#/achievements?wrapped=2025-05-01..2025-05-05", AppRoutes.toHash(route))
        assertEquals(route, AppRoutes.parse("#/achievements?wrapped=2025-05-01..2025-05-05"))
        assertEquals(AppRoute.Achievements, AppRoutes.parse("#/achievements?wrapped=2025-05-05..2025-05-01"))
        assertEquals(AppRoute.Achievements, AppRoutes.parse("#/achievements?wrapped=nope"))
    }

    @Test
    fun `worldmark route round trips`() {
        assertEquals("#/achievements?wrapped=worldmark", AppRoutes.toHash(AppRoute.WrappedWorldmark))
        assertEquals(AppRoute.WrappedWorldmark, AppRoutes.parse("#/achievements?wrapped=worldmark"))
    }
}
