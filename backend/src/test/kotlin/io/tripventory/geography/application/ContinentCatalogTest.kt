package io.tripventory.geography.application

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ContinentCatalogTest {
    private val catalog = ContinentCatalogLoader.loadResource()

    private val canonicalIso3: Set<String> =
        Regex("\"isoAlpha3\"\\s*:\\s*\"([A-Z]{3})\"").findAll(
            String(
                checkNotNull(javaClass.classLoader.getResourceAsStream("catalogue/iso-territories.json")).readBytes(),
                Charsets.UTF_8
            )
        ).map { it.groupValues[1] }.toSet()

    @Test
    fun canonicalTerritoryListHasTheExpectedSize() = assertEquals(249, canonicalIso3.size)

    @Test
    fun everyCanonicalTerritoryHasExactlyOneEntry() {
        assertEquals(249, catalog.territories.size)
        assertEquals(canonicalIso3, catalog.territories.map { it.iso3 }.toSet())
    }

    @Test
    fun integrityIsCleanAgainstTheCanonicalList() = assertEquals(emptyList(), catalog.integrityErrors(canonicalIso3))

    @Test
    fun unknownsAreExplicitAndEveryOtherTerritoryIsPlaced() {
        val unassigned = catalog.territories.filter { it.continent == null }
        assertEquals(setOf("ATF", "BVT", "HMD", "IOT", "SGS", "UMI"), unassigned.map { it.iso3 }.toSet())
        assertEquals(249 - 6, catalog.territories.count { it.continent != null })
        assertTrue(unassigned.all { it.unassignedReason != null })
        assertTrue(catalog.territories.filter { it.continent != null }.all { it.unassignedReason == null })
    }

    @Test
    fun americasSplitAtPanamaColombia() {
        assertEquals("013", catalog.assignmentOf("PAN")?.subregion)
        assertEquals("005", catalog.assignmentOf("COL")?.subregion)
        assertEquals("013", catalog.assignmentOf("MEX")?.subregion)
        assertEquals("021", catalog.assignmentOf("USA")?.subregion)
    }

    @Test
    fun spotChecksMatchM49Placements() {
        assertEquals("015", catalog.assignmentOf("ESH")?.subregion)
        assertEquals("034", catalog.assignmentOf("IRN")?.subregion)
        assertEquals("145", catalog.assignmentOf("CYP")?.subregion)
        assertEquals("154", catalog.assignmentOf("GGY")?.subregion)
        assertEquals("030", catalog.assignmentOf("TWN")?.subregion)
        assertEquals("010", catalog.assignmentOf("ATA")?.continent)
        assertNull(catalog.assignmentOf("ATA")?.subregion)
    }

    @Test
    fun everySubregionBelongsToAKnownContinent() {
        catalog.subregions.values.forEach { sub ->
            assertNotNull(catalog.continents[sub.continent], "Subregion ${sub.code} has no continent")
        }
    }

    @Test
    fun unknownTerritoryReturnsNoAssignment() = assertNull(catalog.assignmentOf("ATLANTIS"))

    @Test
    fun integrityDetectsDuplicatesAndMissingTerritories() {
        val broken = catalog.copy(territories = catalog.territories + catalog.territories.first())
        assertTrue(broken.integrityErrors(canonicalIso3).any { it.startsWith("Duplicate M49 entry") })

        val missing = catalog.copy(territories = catalog.territories.drop(1))
        assertTrue(missing.integrityErrors(canonicalIso3).any { it.startsWith("No M49 entry") })
    }

    @Test
    fun integrityDetectsSubregionOutsideItsContinent() {
        val usa = checkNotNull(catalog.assignmentOf("USA"))
        val broken = catalog.copy(territories = catalog.territories.map {
            if (it.iso3 == "USA") usa.copy(continent = "142") else it
        })
        assertTrue(broken.integrityErrors(canonicalIso3).any { it.startsWith("USA subregion") })
    }
}
