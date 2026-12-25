package io.tripventory.shared.domain

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AppRoutesCountryProfileTest {
    @Test
    fun `parses and encodes country profile route with sections`() {
        assertEquals(AppRoute.CountryProfile("ISL", null), AppRoutes.parse("#/country/ISL"))
        assertEquals(AppRoute.CountryProfile("ISL", null), AppRoutes.parse("#/country/isl"))
        assertEquals(AppRoute.CountryProfile("NORTHERN_CYPRUS", "essentials"), AppRoutes.parse("#/country/northern_cyprus/essentials"))
        assertEquals(AppRoute.CountryProfile("JPN", "landing"), AppRoutes.parse("#/countries/jpn/landing"))

        assertEquals("#/country/ISL", AppRoutes.toHash(AppRoute.CountryProfile("isl", null)))
        assertEquals("#/country/ISL", AppRoutes.toHash(AppRoute.CountryProfile("ISL", "overview")))
        assertEquals("#/country/ISL/plan", AppRoutes.toHash(AppRoute.CountryProfile("ISL", "plan")))
        assertEquals("#/country/JPN/my-story", AppRoutes.toHash(AppRoute.CountryProfile("jpn", "my-story")))
    }

    @Test
    fun `handles uuid and rejects emoji or malformed keys`() {
        val uuid = "550E8400-E29B-41D4-A716-446655440000"
        assertEquals(AppRoute.CountryProfile(uuid.lowercase(), null), AppRoutes.parse("#/country/$uuid"))
        assertEquals("#/country/${uuid.lowercase()}", AppRoutes.toHash(AppRoute.CountryProfile(uuid)))

        assertNull(AppRoutes.normalizeCountryRouteKey("🇮🇸"))
        assertNull(AppRoutes.normalizeCountryRouteKey("Iceland with spaces"))
        assertNull(AppRoutes.normalizeCountryRouteKey("../etc/passwd"))
        assertEquals(AppRoute.Explore("countries"), AppRoutes.parse("#/country/🇮🇸"))
    }
}
