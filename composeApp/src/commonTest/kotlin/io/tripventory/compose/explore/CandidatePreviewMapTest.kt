package io.tripventory.compose.explore

import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.CandidatePreviewSnapshotDto
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreDimension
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
        assertEquals(listOf(place), CandidatePreviewSearch(listOf(place)).filter("gora POL", "PEAK"))
        assertTrue(CandidatePreviewSearch(listOf(place)).filter("góra", "PARK").isEmpty())
        val mapped = previewMapPlaces(listOf(place)).single()
        assertEquals("preview:candidate", mapped.id)
        assertEquals(AutoVisitMode.OFF, mapped.autoVisit)
        assertNull(mapped.rarity)
        assertTrue(mapped.setCodes.isEmpty())
    }

    @Test
    fun `editorial names are searchable without accent or punctuation and order is stable`() {
        val a = place.copy(id = "a", name = "Sagrada Família")
        val b = place.copy(id = "b", name = "Kraków Main Market Square")
        val c = place.copy(id = "c", name = "St. John's")
        val search = CandidatePreviewSearch(listOf(c, a, b))
        assertEquals(listOf(a), search.filter("sagrada familia", null))
        assertEquals(listOf(b), search.filter("krakow", null))
        assertEquals(listOf(c), search.filter("st john", null))
        assertEquals(listOf(b, a, c), search.filter("", null))
    }

    @Test
    fun `exact score filter excludes unknown and criterion order differs from total`() {
        val a = place.copy(id = "a", score = SightScore(990, 500, 500, 500, 500, "fixture", "catalogue:a"))
        val b = place.copy(id = "b", score = SightScore(950, 950, 950, 950, 950, "fixture", "catalogue:b"))
        val search = CandidatePreviewSearch(listOf(place, a, b))
        assertEquals(listOf(b, a, place), search.filter("", null, true))
        assertEquals(listOf(a, b), search.filter("", null, true, SightScoreDimension.WOW, 950))
        assertEquals(listOf(b), search.filter("", null, true, minimumHundredths = 900))
    }

    @Test
    fun `old offline snapshot removes pilot ratings without losing map geometry`() {
        val scored = place.copy(score = SightScore(990, 500, 500, 500, 500, "fixture", "catalogue:candidate"))
        val cached = CandidatePreviewSnapshotDto("cached", listOf(scored))
        val scrubbed = cached.withoutPilotScores()
        assertEquals("cached", scrubbed.revision)
        assertEquals(listOf(place), scrubbed.places)
        assertEquals(scrubbed, scrubbed.withoutPilotScores())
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
