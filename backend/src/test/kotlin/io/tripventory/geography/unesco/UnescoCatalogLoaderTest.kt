package io.tripventory.geography.unesco

import io.tripventory.shared.explore.UnescoKind
import io.tripventory.sights.application.CuratedSightCatalogLoader
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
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
        assertEquals(6611, sites.sumOf { it.components.size })
        assertEquals(53, sites.count { it.countryCodes.size > 1 })
        assertEquals(listOf("PSE"), sites.first { it.unescoRef == "148" }.countryCodes)
        assertEquals(listOf("KOSOVO"), sites.first { it.unescoRef == "724" }.countryCodes)
        assertEquals(listOf("AUS", "NFK"), sites.first { it.unescoRef == "1306" }.countryCodes)
        assertEquals(listOf("USA", "UMI"), sites.first { it.unescoRef == "1326" }.countryCodes)
    }

    @Test
    fun westernFrontPropertyIncludesEveryPublishedComponent() {
        val site = sites.single { it.unescoRef == "1567" }
        assertEquals(139, site.components.size)
        assertEquals((1..139).map { "1567-" + it.toString().padStart(3, '0') }, site.components.map { it.ref })
        assertEquals(listOf("BEL", "FRA"), site.countryCodes)
        val tyneCot = site.components.single { it.ref == "1567-024" }
        assertEquals(50.88722, tyneCot.latitude, 0.00001)
        assertEquals(2.99917, tyneCot.longitude, 0.00001)
    }

    @Test
    fun rejectsMalformedOrIncompleteComponentInventoriesBeforeImport() {
        val loader = UnescoCatalogLoader()
        fun site(ref: String, count: String) = listOf(ref, "", "10", "20", "FRA", "", count)
        val one = listOf(site("1", "1"))
        val valid = listOf("1", "1-001", "10", "20")
        assertEquals(listOf(UnescoComponent("1-001", 10.0, 20.0)), loader.parseComponents(one, listOf(valid))["1"])
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(one, emptyList()) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(listOf(site("1", "-1")), emptyList()) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(listOf(site("1", "2")), listOf(valid, valid)) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(one, listOf(listOf("2", "2-001", "10", "20"))) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(one, listOf(listOf("1", "2-001", "10", "20"))) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(one, listOf(listOf("1", "1-001", "NaN", "20"))) }
        assertFailsWith<IllegalArgumentException> { loader.parseComponents(one, listOf(listOf("1"))) }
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
        val corrected = mapOf("yellowstone" to "28", "everglades" to "76", "serengeti" to "156",
            "kakadu" to "147", "virunga" to "63", "lalibela" to "18", "sagarmatha" to "120")
        assertEquals(corrected, links.filter { it.slug in corrected }.associate { it.slug to it.unescoRef })
        assertTrue(links.none { it.slug == "everest" })
        assertEquals(listOf("120"), UnescoCatalogLoader().relatedRefs("everest"))
    }
}
