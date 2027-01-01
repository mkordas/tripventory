package io.tripventory.e2e

import org.junit.jupiter.api.Tag
import org.junit.jupiter.api.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

@Tag("smoke")
class ExploreResultIdentityTest {
    @Test
    fun `the Colosseum row retains its canonical identity while its artwork and ink state change`() {
        val id = "a1a0a188-efdc-6a1d-2abe-b9980c45fb1c"
        val bare = "explore-result-$id"
        assertEquals(id, catalogueExploreResultId(bare))
        for (state in listOf("ghost", "want", "inked", "go_again")) {
            assertEquals(id, catalogueExploreResultId("$bare-art-ready-$state"))
        }
        assertEquals(
            "#explore-place-list :is([id='$bare'], [id^='$bare-art-ready-'])",
            catalogueExploreResultSelector(id),
        )
        assertNull(catalogueExploreResultId("$bare-art-ready-unknown"))
        assertNull(catalogueExploreResultId("$bare-extra"))
        assertNull(catalogueExploreResultId("explore-result-editorial:colosseum"))
        assertNull(catalogueExploreResultId(null))
        assertFailsWith<IllegalArgumentException> { catalogueExploreResultSelector("$id-art-ready-ghost") }
    }
}
