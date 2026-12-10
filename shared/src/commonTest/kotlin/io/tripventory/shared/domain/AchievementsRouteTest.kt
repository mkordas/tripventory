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
}
