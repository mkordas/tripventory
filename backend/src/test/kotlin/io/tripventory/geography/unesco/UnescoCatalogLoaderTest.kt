package io.tripventory.geography.unesco

import io.tripventory.shared.explore.UnescoKind
import io.tripventory.sights.application.CuratedSightCatalogLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class UnescoCatalogLoaderTest {
    private val sites = UnescoCatalogLoader().sites

    @Test
    fun loadsEveryOfficialPropertyWithAllSevenLocales() {
        assertEquals(1273, sites.size)
        assertTrue(sites.all { it.localizedNames.keys == UnescoCatalogLoader.LOCALES.toSet() })
        assertTrue(sites.all { it.countryCodes.isNotEmpty() })
    }

    @Test
    fun officialCategoriesCoverEveryProperty() {
        val kinds = UnescoCatalogLoader().kindsByRef
        assertEquals(sites.map { it.unescoRef }.toSet(), kinds.keys)
        assertEquals(mapOf(UnescoKind.CULTURAL to 991, UnescoKind.NATURAL to 240, UnescoKind.MIXED to 42), kinds.values.groupingBy { it }.eachCount())
        assertEquals(UnescoKind.CULTURAL, kinds["3"])
        assertEquals(UnescoKind.NATURAL, kinds["1"])
        assertEquals(UnescoKind.MIXED, kinds["274"])
        assertEquals(UnescoKind.MIXED, kinds["1326"])
    }

    @Test
    fun entityIdsAreStableAndUnique() {
        assertEquals(sites.size, sites.map { UnescoCatalogLoader.entityId(it.unescoRef) }.toSet().size)
        assertEquals(UnescoCatalogLoader.entityId("1"), UnescoCatalogLoader.entityId("1"))
    }

    @Test
    fun serialAndTransboundaryPropertiesKeepComponentsOnOneSite() {
        assertEquals(6472, sites.sumOf { it.components.size })
        assertEquals(53, sites.count { it.countryCodes.size > 1 })
        assertEquals(listOf("PSE"), sites.first { it.unescoRef == "148" }.countryCodes)
        assertEquals(listOf("KOSOVO"), sites.first { it.unescoRef == "724" }.countryCodes)
        assertEquals(listOf("AUS", "NFK"), sites.first { it.unescoRef == "1306" }.countryCodes)
        assertEquals(listOf("USA", "UMI"), sites.first { it.unescoRef == "1326" }.countryCodes)
    }

    @Test
    fun geographicAssociationsUseRealPropertiesWithoutChangingIdentityMapping() {
        val loader = UnescoCatalogLoader()
        assertEquals(listOf("438"), loader.relatedRefs("great-wall"))
        assertEquals(UnescoKind.CULTURAL, loader.relatedKind("great-wall"))
        assertEquals(listOf("303", "355"), loader.relatedRefs("iguazu-falls"))
        assertEquals(UnescoKind.NATURAL, loader.relatedKind("iguazu-falls"))
        assertTrue(loader.curatedLinks.none { it.slug in loader.relatedRefsBySlug })
        val slugs = CuratedSightCatalogLoader().catalogs.flatMap { it.entries }.map { it.slug }.toSet()
        assertTrue(loader.relatedRefsBySlug.keys.all { it in slugs })
        assertEquals(listOf("ARG"), sites.single { it.unescoRef == "303" }.countryCodes)
        assertEquals(listOf("BRA"), sites.single { it.unescoRef == "355" }.countryCodes)
        assertTrue(loader.relatedRefs("unknown").isEmpty())
        assertEquals(mapOf("303" to "Iguazu National Park · Argentina", "355" to "Iguaçu National Park · Brazil"),
            loader.relatedLabels("iguazu-falls", "en"))
        assertTrue(loader.relatedLabels("iguazu-falls", "pl").getValue("355").endsWith("Brazylia"))
        assertEquals(loader.relatedLabels("great-wall", "en"), loader.relatedLabels("great-wall", "unsupported"))
        assertTrue(loader.relatedLabels("unknown", "en").isEmpty())
    }

    @Test
    fun reviewedCuratedMappingIsOneToOneAndPointsAtRealSightsAndProperties() {
        val links = UnescoCatalogLoader().curatedLinks
        assertTrue(links.size > 50, "the reviewed mapping should cover the well-known UNESCO sights")
        assertEquals(links.size, links.map { it.slug }.toSet().size)
        assertEquals(links.size, links.map { it.unescoRef }.toSet().size)
        val curatedSlugs = CuratedSightCatalogLoader().catalogs.flatMap { it.entries }.map { it.slug }.toSet()
        assertTrue(links.all { it.slug in curatedSlugs }, "unknown curated slugs: ${links.filter { it.slug !in curatedSlugs }}")
        assertEquals("91", links.first { it.slug == "colosseum" }.unescoRef)
        assertEquals("274", links.first { it.slug == "machu-picchu" }.unescoRef)
    }
}
