package io.tripventory.story.signature

import io.tripventory.geography.unesco.UnescoCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SignaturePlaceCatalogIntegrityTest {
    private val loader = SignaturePlaceCatalogLoader(UnescoCatalogLoader())

    @Test
    fun loadsGlobalEquivalentsWithoutSection46Conflicts() {
        assertTrue(loader.equivalents.size >= 55, "Expected broad global coverage, got ${loader.equivalents.size}")
        val mappedRefs = loader.equivalents.map { it.attractionUnescoRef }.toSet()
        // Core acceptance towns
        assertTrue("717" in mappedRefs, "Siena (717) must be mapped")
        assertTrue("990" in mappedRefs, "Assisi (990) must be mapped")
        assertTrue("394" in mappedRefs, "Venice (394) must be mapped")
        // Global diversity
        val regions = loader.equivalents.map { it.cityCountryIso3 }.toSet()
        assertTrue("VNM" in regions && "COL" in regions && "KEN" in regions && "GTM" in regions)
        // Strict §4.6 / OD-53 exclusions
        SignaturePlaceCatalogLoader.EXCLUDED_CONFLATED_UNESCO_REFS.forEach { ref ->
            assertFalse(ref in mappedRefs, "Conflated ref $ref must never appear in city-attraction-equivalents.tsv")
        }
    }

    @Test
    fun neverPreselectsLargeMultiPurposeCitiesOrConflatedPairs() {
        val rules = loader.signatureRules
        assertTrue(rules.isNotEmpty())
        val paris = rules.filter { it.cityName.equals("Paris", ignoreCase = true) }
        assertTrue(paris.isNotEmpty() && paris.none { it.preselectAllowed })
        val london = rules.filter { it.cityName.equals("London", ignoreCase = true) }
        assertTrue(london.isNotEmpty() && london.none { it.preselectAllowed })
        val conflated = rules.filter { it.attractionUnescoRef in setOf("91", "395", "174") }
        assertEquals(3, conflated.size)
        assertTrue(conflated.none { it.preselectAllowed })
        assertTrue(conflated.all { it.reviewStatus == "OWNER_DECISION_REQUIRED" })
    }
}
