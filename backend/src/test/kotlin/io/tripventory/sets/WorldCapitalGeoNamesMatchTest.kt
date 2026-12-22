package io.tripventory.sets

import io.tripventory.sets.application.CapitalGeoNamesMatcher
import io.tripventory.sets.application.WorldSetCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** TV-1015: pinned GeoNames ids on capitals and documented homonym review. */
class WorldCapitalGeoNamesMatchTest {
    private val catalog by lazy { WorldSetCatalogLoader().catalog }

    @Test
    fun `every capital row carries a positive GeoNames id`() {
        assertEquals(WorldSetCatalogLoader.CAPITAL_COUNT, catalog.capitals.size)
        assertTrue(catalog.capitals.all { it.geonameId != null && it.geonameId!! > 0 })
        assertEquals("12226438", catalog.capitals.single { it.iso3 == "GNQ" }.geonameId.toString())
    }

    @Test
    fun `homonym capitals San Jose and Hanoi have multiple snapshot candidates by primary name`() {
        val sanJoseCandidates = listOf(
            CapitalGeoNamesMatcher.Candidate(3_621_841, "San José", 31_430),
            CapitalGeoNamesMatcher.Candidate(3_621_849, "San José", 335_007),
        )
        assertEquals(2, CapitalGeoNamesMatcher.candidateIds("CR", "San José", sanJoseCandidates).size)
        assertEquals(3_621_849L, catalog.capitals.single { it.iso3 == "CRI" }.geonameId)

        val hanoiCandidates = listOf(
            CapitalGeoNamesMatcher.Candidate(1_581_130, "Hanoi", 8_053_663),
            CapitalGeoNamesMatcher.Candidate(8_554_466, "Hanoi", 0),
        )
        assertEquals(2, CapitalGeoNamesMatcher.candidateIds("VN", "Hanoi", hanoiCandidates).size)
        assertEquals(1_581_130L, catalog.capitals.single { it.iso3 == "VNM" }.geonameId)
    }

    @Test
    fun `city identity review lists tiebreak rows for San Jose and Hanoi`() {
        val text = requireNotNull(javaClass.classLoader.getResourceAsStream("catalogue/sets/city-identity-review.tsv")) {
            "missing city-identity-review.tsv"
        }.use { String(it.readBytes(), Charsets.UTF_8) }
        val rows = text.lineSequence()
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .drop(1)
            .map { it.split('\t') }
            .associate { parts -> parts[0] to parts[4] }
        assertTrue(rows.getValue("CRI").contains("|"))
        assertTrue(rows.getValue("VNM").contains("|"))
    }
}