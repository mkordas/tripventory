package io.tripventory.achievements.infrastructure

import io.tripventory.geography.api.LanguagePreferences
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.sights.application.CuratedSightCatalog
import io.tripventory.sights.application.CuratedSightDefinition
import io.tripventory.sights.application.SightCatalogRepository
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.util.UUID

class SightAchievementMembershipTest {
    private val userId = UUID.fromString("22222222-2222-4222-8222-222222222222")
    private val machuPicchu = UUID.fromString("33333333-3333-4333-8333-333333333333")
    private val everest = UUID.fromString("44444444-4444-4444-8444-444444444444")
    private val yellowstone = UUID.fromString("55555555-5555-4555-8555-555555555555")

    /** Visited geo entity ids per collection code; anything else is unvisited. */
    private fun membership(
        visitedByCode: Map<String, List<UUID>>,
        kinds: Map<UUID, UnescoKind> = emptyMap(),
        editionAvailable: Boolean = false,
    ) = SightAchievementMembership(object : SightCatalogRepository {
        override fun unescoEditionAvailable() = editionAvailable
        override fun findUnescoKinds(placeIds: Set<UUID>) = kinds.filterKeys { it in placeIds }
        override fun countActiveEntries(collectionCode: String): Int = 0
        override fun findVisitedGeoEntityIds(userId: UUID, collectionCode: String): List<UUID> =
            visitedByCode[collectionCode].orEmpty()
        override fun findCollectionMembers(placeIds: Set<UUID>, collectionCodes: List<String>): Map<String, Set<UUID>> =
            collectionCodes.associateWith { code -> visitedByCode[code].orEmpty().filterTo(linkedSetOf()) { it in placeIds } }
        override fun findCatalogItems(userId: UUID, collectionCode: String, language: LanguagePreferences): List<SightCatalogItemDto> =
            emptyList()
        override fun syncCatalog(catalog: CuratedSightCatalog) = Unit
        override fun syncStandaloneSights(entries: List<io.tripventory.sights.application.CuratedSightDefinition>) = Unit
        override fun reconcileCountryRelationships(entries: List<CuratedSightDefinition>) = Unit
    })

    @Test
    fun `world icons come only from the world icons collection`() {
        val sets = membership(mapOf("WORLD_ICONS_250" to listOf(machuPicchu), "WORLD_PEAKS_VOLCANOES" to listOf(everest)))
            .let { it.collectedBySet(it.load(userId)) }

        assertEquals(setOf(machuPicchu.toString()), sets.getValue("WORLD_ICONS_250"))
    }

    @Test
    fun `islands and nature is the union of the nature collections without duplicates`() {
        val sets = membership(
            mapOf(
                "WORLD_PEAKS_VOLCANOES" to listOf(everest),
                "WORLD_NATIONAL_PARKS" to listOf(yellowstone, everest),
                "WORLD_ICONS_250" to listOf(machuPicchu),
            ),
        ).let { it.collectedBySet(it.load(userId)) }

        assertEquals(setOf(everest.toString(), yellowstone.toString()), sets.getValue("ISLANDS_AND_NATURE"))
    }

    @Test
    fun `UNESCO kinds are disjoint canonical members and unresolved editions cannot award`() {
        val visited = mapOf("WORLD_UNESCO" to listOf(machuPicchu, yellowstone), "WORLD_ICONS_250" to listOf(machuPicchu))
        val kinds = mapOf(machuPicchu to UnescoKind.MIXED, yellowstone to UnescoKind.NATURAL, everest to UnescoKind.NATURAL)
        val ready = membership(visited, kinds, editionAvailable = true)
        val sets = ready.collectedBySet(ready.load(userId))
        assertEquals(setOf(machuPicchu.toString(), yellowstone.toString()), sets.getValue("UNESCO_SITES"))
        assertEquals(setOf(machuPicchu.toString()), sets.getValue("UNESCO_MIXED"))
        assertEquals(setOf(yellowstone.toString()), sets.getValue("UNESCO_NATURAL"))
        assertEquals(emptySet<String>(), sets.getValue("UNESCO_CULTURAL"))
        assertEquals(setOf("WORLD_ICONS_250", "ISLANDS_AND_NATURE", "UNESCO_SITES", "UNESCO_CULTURAL", "UNESCO_NATURAL", "UNESCO_MIXED"), ready.resolvedSets())
        val unavailable = membership(visited, kinds)
        assertEquals(false, "UNESCO_SITES" in unavailable.collectedBySet(unavailable.load(userId)))
    }

    @Test
    fun `both sight sets are declared as resolved`() {
        assertEquals(setOf("WORLD_ICONS_250", "ISLANDS_AND_NATURE"), membership(emptyMap()).resolvedSets())
    }
}
