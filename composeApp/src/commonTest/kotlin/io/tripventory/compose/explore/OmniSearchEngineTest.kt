package io.tripventory.compose.explore

import io.tripventory.compose.icons.CollectibleCategory
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.api.CountryItemDto
import io.tripventory.shared.api.PlaceDto
import io.tripventory.shared.api.SightCatalogItemDto
import io.tripventory.shared.domain.RarityTier
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OmniSearchEngineTest {
    private val countries = listOf(
        CountryItemDto(
            geoEntityId = "c-fr",
            name = "France",
            isoAlpha2 = "FR",
            isoAlpha3 = "FRA",
            mapKey = "FR",
            flagEmoji = "🇫🇷",
            visited = true,
            annualVisitors = 90_000_000L
        ),
        CountryItemDto(
            geoEntityId = "c-bt",
            name = "Bhutan",
            isoAlpha2 = "BT",
            isoAlpha3 = "BTN",
            mapKey = "BT",
            flagEmoji = "🇧🇹",
            visited = false,
            annualVisitors = 40_000L
        )
    )

    private val sights = listOf(
        SightCatalogItemDto(
            catalogEntryId = "s1",
            geoEntityId = "g-colosseum",
            rank = 1,
            categoryCode = "CULTURAL",
            name = "Colosseum",
            countryName = "Italy",
            visited = true
        ),
        SightCatalogItemDto(
            catalogEntryId = "s2",
            geoEntityId = "g-iguazu",
            rank = 6,
            categoryCode = "NATURAL",
            name = "Iguazú Falls",
            countryName = "Argentina, Brazil",
            visited = false
        )
    )

    private val airports = listOf(
        AirportSnapshotEntryDto(
            geoEntityId = "a-fra",
            iataCode = "FRA",
            icaoCode = "EDDF",
            name = "Frankfurt Airport",
            cityName = "Frankfurt",
            countryName = "Germany",
            lifecycleStatus = "ACTIVE",
            annualPassengers = 60_000_000L,
            rarityTier = "COMMON"
        ),
        AirportSnapshotEntryDto(
            geoEntityId = "a-pbh",
            iataCode = "PBH",
            icaoCode = "VQPR",
            name = "Paro Airport",
            cityName = "Paro",
            countryName = "Bhutan",
            lifecycleStatus = "ACTIVE",
            annualPassengers = 300_000L,
            rarityTier = "LEGENDARY"
        )
    )

    @Test
    fun `short queries return empty local results`() {
        assertEquals(emptyList(), OmniSearchEngine.searchLocal("", countries, sights, airports, emptySet()))
        assertEquals(emptyList(), OmniSearchEngine.searchLocal("F", countries, sights, airports, emptySet()))
    }

    @Test
    fun `searchLocal finds countries sights and airports with rarity and visited status`() {
        val fraResults = OmniSearchEngine.searchLocal("FRA", countries, sights, airports, setOf("a-fra"))
        assertEquals(2, fraResults.size)
        val country = fraResults.first { it.category == OmniSearchCategory.COUNTRIES }
        assertEquals("c-fr", country.id)
        assertEquals(RarityTier.COMMON, country.rarityTier)
        assertTrue(country.visited)

        val airport = fraResults.first { it.category == OmniSearchCategory.AIRPORTS }
        assertEquals("a-fra", airport.id)
        assertEquals(RarityTier.COMMON, airport.rarityTier)
        assertTrue(airport.visited)

        val bhutanResults = OmniSearchEngine.searchLocal("Bhutan", countries, sights, airports, emptySet())
        assertEquals(2, bhutanResults.size)
        assertEquals(RarityTier.LEGENDARY, bhutanResults.first { it.id == "c-bt" }.rarityTier)
        assertEquals(RarityTier.LEGENDARY, bhutanResults.first { it.id == "a-pbh" }.rarityTier)

        val sightResults = OmniSearchEngine.searchLocal("Colosseum", countries, sights, airports, emptySet())
        assertEquals(1, sightResults.size)
        assertEquals(OmniSearchCategory.UNESCO_NATURE, sightResults.first().category)
        assertEquals(CollectibleCategory.MONUMENT, sightResults.first().emblem)
        assertTrue(sightResults.first().visited)
    }

    @Test
    fun `official kind filters before result cap and supports independent rarity and category`() {
        val natural = sights[1].copy(categoryCode = "WATERFALL", unescoKind = "NATURAL", rarityTier = "RARE")
        val cultural = sights[0].copy(categoryCode = "LANDMARK", unescoKind = "CULTURAL", rarityTier = "EPIC")
        val unknown = sights[0].copy(geoEntityId = "unknown", rank = 0)
        val kinds = setOf(io.tripventory.shared.explore.UnescoKind.NATURAL)
        val results = OmniSearchEngine.searchLocal("", countries, listOf(unknown, cultural, natural), airports, emptySet(),
            kinds, setOf(RarityTier.RARE), sightLimit = 1)
        assertEquals(listOf(natural.geoEntityId), results.map { it.id })
        assertEquals("WATERFALL", results.single().attractionCategory)
        assertEquals(io.tripventory.shared.explore.UnescoKind.NATURAL, results.single().unescoKind)
        assertEquals(emptyList(), OmniSearchEngine.searchLocal("", countries, listOf(cultural, natural), airports, emptySet(), kinds, setOf(RarityTier.EPIC)))
    }

    @Test
    fun `mergeRemotePlaces deduplicates by geoEntityId and keeps local richer entry`() {
        val local = OmniSearchEngine.searchLocal("France", countries, sights, airports, emptySet())
        val remote = listOf(
            PlaceDto("c-fr", "TERRITORIAL_UNIT", "France", "ACTIVE"),
            PlaceDto("city-paris", "CITY", "Paris", "ACTIVE", countryName = "France"),
            PlaceDto("attr-eiffel", "ATTRACTION", "Eiffel Tower", "ACTIVE", countryName = "France")
        )
        val merged = OmniSearchEngine.mergeRemotePlaces(local, remote)
        assertEquals(3, merged.size)
        assertEquals(RarityTier.COMMON, merged.first { it.id == "c-fr" }.rarityTier)
        assertEquals(OmniSearchCategory.CITIES, merged.first { it.id == "city-paris" }.category)
        assertEquals(OmniSearchCategory.UNESCO_NATURE, merged.first { it.id == "attr-eiffel" }.category)
    }

    @Test
    fun `filterResults filters by category and rarity tiers`() {
        val all = OmniSearchEngine.searchLocal("Bhutan", countries, sights, airports, emptySet()) +
            OmniSearchEngine.searchLocal("FRA", countries, sights, airports, setOf("a-fra"))

        val airportsOnly = OmniSearchEngine.filterResults(all, OmniSearchCategory.AIRPORTS, emptySet())
        assertTrue(airportsOnly.all { it.category == OmniSearchCategory.AIRPORTS })

        val legendaryOnly = OmniSearchEngine.filterResults(all, OmniSearchCategory.ALL, setOf(RarityTier.LEGENDARY))
        assertEquals(setOf("c-bt", "a-pbh"), legendaryOnly.map { it.id }.toSet())
    }

    @Test
    fun `computeRarityTallies counts collected and total per tier`() {
        val tallies = OmniSearchEngine.computeRarityTallies(countries, airports, setOf("a-fra"), OmniSearchCategory.ALL)
        assertEquals(2, tallies.getValue(RarityTier.COMMON).collected)
        assertEquals(2, tallies.getValue(RarityTier.COMMON).total)
        assertEquals(0, tallies.getValue(RarityTier.LEGENDARY).collected)
        assertEquals(2, tallies.getValue(RarityTier.LEGENDARY).total)

        val countriesOnly = OmniSearchEngine.computeRarityTallies(countries, airports, setOf("a-fra"), OmniSearchCategory.COUNTRIES)
        assertEquals(1, countriesOnly.getValue(RarityTier.COMMON).total)
        assertEquals(1, countriesOnly.getValue(RarityTier.LEGENDARY).total)
    }

    @Test
    fun `WorldSetSummary fraction clamps empty and overfull counts`() {
        val empty = WorldSetSummary("e", "Empty", null, 0, 0, CollectibleCategory.UNESCO)
        val half = WorldSetSummary("h", "Half", null, 5, 10, CollectibleCategory.UNESCO)
        val over = WorldSetSummary("o", "Over", null, 12, 10, CollectibleCategory.UNESCO)
        assertEquals(0f, empty.fraction())
        assertEquals(0.5f, half.fraction())
        assertEquals(1f, over.fraction())
    }
}
