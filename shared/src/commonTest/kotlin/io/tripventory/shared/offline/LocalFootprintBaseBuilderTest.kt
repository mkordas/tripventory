package io.tripventory.shared.offline

import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.VisitTimelineEntryDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class LocalFootprintBaseBuilderTest {
    private val places = listOf(
        PlaceSnapshotEntryDto("paris", "CITY", "Paris", parentCountryIds = listOf("fr"), rarityTier = "COMMON"),
        PlaceSnapshotEntryDto("louvre", "ATTRACTION", "Louvre", parentCountryIds = listOf("fr"), withinCityBoundaryParentId = "paris", rarityTier = "RARE"),
        PlaceSnapshotEntryDto("rome", "CITY", "Rome", parentCountryIds = listOf("it"), rarityTier = "COMMON"),
        PlaceSnapshotEntryDto("colosseum", "ATTRACTION", "Colosseum", parentCountryIds = listOf("it"), withinCityBoundaryParentId = "rome", rarityTier = "RARE"),
    )
    private fun visit(entity: String, source: String = "USER") = VisitTimelineEntryDto(
        "visit:v-$entity", "VISIT", "act-$entity", entity, entity, "2024-05-01", null, "EXACT_DAY", source, "USER_RECORDED"
    )
    private fun pendingVisit(entity: String) = PendingMutation(
        "123e4567-e89b-42d3-a456-426614174000", "VISIT_CREATE",
        """{"visit":{"geoEntityId":"$entity","precision":"EXACT_DAY","startsOn":"2025-01-02"}}""", null, 1L
    )

    @Test
    fun `a pending visit to a new country adds that country and its tp`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places, serverCountryIds = listOf("fr")))
        val delta = LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("colosseum")))
        assertEquals(1, delta.newCountries)
        assertTrue((delta.tpGain ?: 0) > 0)
        assertEquals(1, delta.pendingEdits)
    }

    @Test
    fun `a pending visit inside a country the server already counts adds no country`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places, serverCountryIds = listOf("fr")))
        assertEquals(0, LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("louvre"))).newCountries)
    }

    @Test
    fun `derived propagation rows are never base facts`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places, visits = listOf(visit("rome", "DERIVED_PROPAGATION"), visit("paris"))))
        assertEquals(listOf("v-paris"), base.visits.map { it.visitId })
    }

    @Test
    fun `a place without a known tier earns no tp`() {
        val noTier = places.map { it.copy(rarityTier = null) }
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = noTier, serverCountryIds = listOf("fr")))
        assertEquals(0, LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("colosseum"))).tpGain)
    }

    @Test
    fun `an empty outbox gives an empty delta`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places))
        assertTrue(LocalFootprintBaseBuilder.delta(base, emptyList()).isEmpty)
    }

    @Test
    fun `an unknown cache withholds the tp gain and unprojected edits are not counted`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places, serverCountryIds = listOf("fr")))
        val toggle = PendingMutation("123e4567-e89b-42d3-a456-426614174009", "COLLECTION_MEMBER_TOGGLE", """{"collectionMember":{"collectionId":"c","geoEntityId":"x","member":true}}""", null, 2L)
        assertEquals(null, LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("colosseum")), tpKnown = false).tpGain)
        assertTrue(LocalFootprintBaseBuilder.delta(base, listOf(toggle)).isEmpty)
    }

    @Test
    fun `a conflicted edit alone still shows as held back`() {
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = places))
        val d = LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("colosseum").copy(state = MutationState.CONFLICT)))
        assertEquals(1, d.heldBackEdits)
        assertTrue(!d.isEmpty)
    }

    @Test
    fun `an entity with two candidate parents never adds a guessed country`() {
        val twoParents = places + PlaceSnapshotEntryDto("border", "ATTRACTION", "Border sight", parentCountryIds = listOf("fr", "it"))
        val base = LocalFootprintBaseBuilder.build(LocalFootprintSources(places = twoParents))
        assertEquals(0, LocalFootprintBaseBuilder.delta(base, listOf(pendingVisit("border"))).newCountries)
    }
}
