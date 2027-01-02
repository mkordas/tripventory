package io.tripventory.shared.domain

import io.tripventory.shared.api.FounderTextField
import kotlin.test.Test
import kotlin.test.assertEquals

class FounderRouteTest {
    private val place = "3f2c9a52-7b1e-4c1a-9d57-0d3a1f0c6a11"

    @Test
    fun `founder pages keep their address after a refresh`() {
        listOf(
            AppRoute.Founder() to "#/michal",
            AppRoute.Founder("journey", "lake-garda-2025") to "#/michal/journey/lake-garda-2025",
            AppRoute.Founder("collection", "worth-flying-for") to "#/michal/collection/worth-flying-for",
            AppRoute.Founder("story", "could-live") to "#/michal/story/could-live",
            AppRoute.Founder("compare") to "#/michal/compare",
            AppRoute.Founder("studio") to "#/michal/studio",
            AppRoute.Founder("studio", place) to "#/michal/studio/$place",
        ).forEach { (route, hash) ->
            assertEquals(hash, AppRoutes.toHash(route))
            assertEquals(route, AppRoutes.parse(hash))
        }
    }

    @Test
    fun `an unusable founder address opens the profile`() {
        listOf("#/michal/journey", "#/michal/journey/<script>", "#/michal/unknown/x", "#/michal/story/" + "a".repeat(81)).forEach {
            assertEquals(AppRoute.Founder(), AppRoutes.parse(it), it)
        }
        assertEquals(AppRoute.Founder("studio"), AppRoutes.parse("#/michal/studio/not-a-place"))
    }

    @Test
    fun `a place page leads with the verdict and then useful advice`() {
        assertEquals(listOf("VERDICT", "INSIDER_TIP"), FounderTextField.lead(FounderTextField.entries.map { it.name }))
        assertEquals(listOf("FIRST_IMPRESSION", "INSIDER_TIP"), FounderTextField.lead(listOf("INSIDER_TIP", "FIRST_IMPRESSION")))
        assertEquals(listOf("VIEWPOINT"), FounderTextField.lead(listOf("VIEWPOINT")))
        assertEquals(emptyList(), FounderTextField.lead(listOf("UNKNOWN_FIELD")))
    }
}
