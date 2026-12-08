package io.tripventory.compose

import io.tripventory.shared.api.CountryItemDto
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class CountryDefinitionActionsTest {
    private fun country(mapKey: String, vararg codes: String, replacedBy: List<String> = emptyList()) =
        CountryItemDto(geoEntityId = mapKey, name = mapKey, mapKey = mapKey, categoryCodes = codes.toList(), replacedByCategories = replacedBy)

    private val base = setOf("UN_MEMBER_STATE")

    @Test
    fun aSplitUnitThatIsNotCountedOffersTheSplitAndTheDependentTerritories() {
        val janMayen = country("JAN_MAYEN", "ISO_EXPANDED_SJ", "SPECIAL_AREA")
        val actions = definitionActions(janMayen, base)
        assertEquals(DefinitionAction.Kind.SPLIT, actions.first().kind)
        assertEquals(setOf("ISO_EXPANDED_SJ"), actions.first().add)
        assertTrue(actions.any { it.kind == DefinitionAction.Kind.INCLUDE && it.code == "ISO_3166_1_ENTITY" })
    }

    @Test
    fun aSplitUnitThatCountsOffersToMergeAgain() {
        val svalbard = country("SVALBARD", "ISO_EXPANDED_SJ")
        val actions = definitionActions(svalbard, base + "ISO_EXPANDED_SJ")
        assertEquals(listOf(DefinitionAction.Kind.MERGE), actions.map { it.kind })
        assertEquals(setOf("ISO_EXPANDED_SJ"), actions.single().remove)
    }

    @Test
    fun theCombinedEntryCountedThroughIsoOffersToSplitAndToStopCounting() {
        val combined = country("SJM", "ISO_3166_1_ENTITY", "DEPENDENT_TERRITORY", replacedBy = listOf("ISO_EXPANDED_SJ"))
        val actions = definitionActions(combined, base + "ISO_3166_1_ENTITY")
        assertEquals(listOf(DefinitionAction.Kind.SPLIT, DefinitionAction.Kind.EXCLUDE), actions.map { it.kind })
    }

    @Test
    fun aPlainCountryIsNeverOfferedTheDependentTerritoriesSwitch() {
        val kazakhstan = country("KAZ", "UN_MEMBER_STATE", "ISO_3166_1_ENTITY")
        assertTrue(definitionActions(kazakhstan, base + "ISO_3166_1_ENTITY").isEmpty())
        assertTrue(definitionActions(kazakhstan, base).isEmpty())
    }

    @Test
    fun anUncountedPlainTerritoryOffersItsCategoryAndACountedOneOffersToStop() {
        val kosovo = country("KOSOVO", "DE_FACTO_KOSOVO")
        assertEquals(setOf("DE_FACTO_KOSOVO"), definitionActions(kosovo, base).single().add)
        val counted = definitionActions(kosovo, base + "DE_FACTO_KOSOVO").single()
        assertEquals(DefinitionAction.Kind.EXCLUDE, counted.kind)
        assertEquals(base + "DE_FACTO_KOSOVO" - "DE_FACTO_KOSOVO", counted.apply(base + "DE_FACTO_KOSOVO"))
    }

    @Test
    fun theUnMemberBaseIsNeverOffered() {
        assertEquals(emptyList(), definitionActions(country("FRA", "UN_MEMBER_STATE"), base))
    }

    @Test
    fun antarcticaHasItsOwnSwitchAndStopsCountingWithIt() {
        val antarctica = country("ANTARCTICA", "ISO_3166_1_ENTITY", "SPECIAL_AREA")
        val on = definitionActions(antarctica, base)
        assertEquals(listOf(DefinitionAction.Kind.INCLUDE), on.map { it.kind })
        assertEquals("SPECIAL_AREA", on.single().code)
        val off = definitionActions(antarctica, base + "SPECIAL_AREA")
        assertEquals(listOf(DefinitionAction.Kind.EXCLUDE), off.map { it.kind })
        assertEquals(setOf("SPECIAL_AREA"), off.single().remove)
    }

    @Test
    fun aSplitUnitDoesNotGetTheSpecialAreaSwitch() {
        val actions = definitionActions(country("SABA", "ISO_EXPANDED_BQ", "SPECIAL_AREA"), base)
        assertTrue(actions.none { it.code == "SPECIAL_AREA" })
    }
}

class CountryBenchmarksTest {
    private fun c(id: String, visitors: Long, population: Long) = CountryItemDto(geoEntityId = id, name = id, mapKey = id, annualVisitors = visitors, population = population)

    @Test
    fun sharesRankACountryAgainstAllOthers() {
        val benchmarks = CountryBenchmarks.of(listOf(c("a", 100, 10), c("b", 1_000, 100), c("c", 64_000, 1_000), c("d", 90_000_000, 10_000)))
        // 64k visitors beat 2 of 4 countries (about half), far from the top.
        assertEquals(0.5f + 0.125f, benchmarks.visitorShare(64_000)!!, 0.001f)
        assertEquals(0.125f, benchmarks.populationShare(10)!!, 0.001f)
        assertEquals(null, benchmarks.visitorShare(null))
    }

    @Test
    fun aDuplicateCountryCountsOnce() {
        val benchmarks = CountryBenchmarks.of(listOf(c("a", 1, 1), c("a", 1, 1), c("b", 2, 2)))
        assertEquals(0.25f, benchmarks.visitorShare(1)!!, 0.001f)
    }
}
