package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals

class AppRoutesSettingsTest {
    @Test
    fun `parses settings root and every canonical group deep link`() {
        assertEquals(AppRoute.Settings(null), AppRoutes.parse("#/settings"))
        assertEquals("#/settings", AppRoutes.toHash(AppRoute.Settings()))

        val expectedGroups = listOf(
            "account",
            "travel-counting",
            "personal-fit",
            "privacy",
            "language",
            "data",
            "about",
            "danger-zone"
        )
        assertEquals(expectedGroups, AppRoutes.SETTINGS_GROUPS)

        expectedGroups.forEach { slug ->
            assertEquals(AppRoute.Settings(slug), AppRoutes.parse("#/settings/$slug"))
            assertEquals(AppRoute.Settings(slug), AppRoutes.parse("#/SETTINGS/${slug.uppercase()}"))
            assertEquals("#/settings/$slug", AppRoutes.toHash(AppRoute.Settings(slug)))
        }
    }

    @Test
    fun `unknown settings group falls back to settings root`() {
        assertEquals(AppRoute.Settings(null), AppRoutes.parse("#/settings/nonexistent"))
        assertEquals(AppRoute.Settings(null), AppRoutes.parse("#/settings/"))
    }
}
