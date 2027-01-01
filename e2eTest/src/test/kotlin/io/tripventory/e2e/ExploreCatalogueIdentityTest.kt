package io.tripventory.e2e

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test

class ExploreCatalogueIdentityTest {
    @Test @Tag("smoke")
    fun `art readiness cannot change the identity of the selected catalogue action`() {
        val id = "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c"
        val action = listOf("explore-place-open-$id")
        assertEquals(id, catalogueExploreActionId("explore-result-$id", action))
        assertEquals(id, catalogueExploreActionId("explore-result-$id-art-ready-ghost", action))
        assertEquals(id, catalogueExploreActionId("explore-result-$id-art-ready-inked", action))
        assertNull(catalogueExploreActionId("explore-result-$id", emptyList()))
        assertNull(catalogueExploreActionId("explore-result-sight:colosseum-art-ready-ghost", action))
        assertNull(catalogueExploreActionId("explore-result-$id", action + action))
        assertNull(catalogueExploreActionId("explore-result-$id-art-ready-ghost", listOf("explore-place-open-other")))
    }
}
