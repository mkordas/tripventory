package io.tripventory.compose.explore

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreIndex
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.MapNode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CandidatePreviewMapTest {
    private val place = CandidatePreviewPlaceDto(
        "candidate", "Test mountain", listOf("POL"), "PEAK", 49.0, 20.0,
        aliases = listOf("Góra"),
    )

    @Test
    fun `search aliases and country codes while keeping research ID separate`() {
        assertEquals(listOf(place), filterPreviewPlaces(listOf(place), "góra POL", "PEAK"))
        assertTrue(filterPreviewPlaces(listOf(place), "góra", "PARK").isEmpty())
        val mapped = previewMapPlaces(listOf(place)).single()
        assertEquals("preview:candidate", mapped.id)
        assertEquals(AutoVisitMode.OFF, mapped.autoVisit)
        assertNull(mapped.rarity)
        assertTrue(mapped.setCodes.isEmpty())
    }

    @Test
    fun `world clusters cover every preview candidate exactly once`() {
        val candidates = List(5000) { i ->
            place.copy(id = "candidate-$i", latitude = -60.0 + (i % 120), longitude = -179.0 + (i % 358))
        }
        val index = ExploreIndex(previewMapPlaces(candidates))
        val ids = index.nodes(ExploreQuery(), ExploreState.EMPTY, 1).flatMap {
            when (it) {
                is MapNode.Place -> listOf(it.id)
                is MapNode.Cluster -> it.memberIds
            }
        }
        assertEquals(candidates.size, ids.size)
        assertEquals(candidates.map { "preview:" + it.id }.toSet(), ids.toSet())
    }

    @Test
    fun `duplicate known identities fail closed without merging places`() {
        val first = place.copy(canonicalIdentity = "curated:example")
        assertFailsWith<IllegalArgumentException> {
            CandidatePreviewSnapshotDto("revision", listOf(first, first.copy(id = "other")))
        }
    }
}
