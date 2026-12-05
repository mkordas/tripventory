package io.tripventory.shared.catalog

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TopSightsCatalogTest {
    @Test
    fun `all curated top sights have valid metadata and translations in all seven supported languages`() {
        val entries = TopSightsCatalog.entries
        assertEquals(15, entries.size)
        assertEquals(entries.size, entries.map { it.slug }.toSet().size, "Slugs must be unique")
        assertEquals(entries.size, entries.map { it.rank }.toSet().size, "Ranks must be unique")
        assertEquals(entries.size, entries.map { it.geoEntityId }.toSet().size, "Canonical geoEntityIds must be unique")
        assertEquals(entries.size, entries.map { it.catalogEntryId }.toSet().size, "Catalog entry IDs must be unique")

        val expectedLanguages = setOf("en", "pl", "de", "es", "fr", "it", "pt")
        assertEquals(expectedLanguages, TopSightsCatalog.supportedLanguages.toSet())

        entries.forEach { entry ->
            assertTrue(entry.rank > 0)
            assertTrue(entry.categoryCode == "CULTURAL" || entry.categoryCode == "NATURAL")
            assertTrue(entry.countryCodes.isNotEmpty())
            assertTrue(entry.latitude in -90.0..90.0)
            assertTrue(entry.longitude in -180.0..180.0)
            expectedLanguages.forEach { lang ->
                val name = TopSightsCatalog.localizedName(entry, lang)
                val description = TopSightsCatalog.localizedDescription(entry, lang)
                val countryLabel = TopSightsCatalog.localizedCountryLabel(entry, lang)
                assertTrue(name.isNotBlank(), "Missing $lang name for ${entry.slug}")
                assertTrue(description.isNotBlank(), "Missing $lang description for ${entry.slug}")
                assertTrue(!countryLabel.isNullOrBlank(), "Missing $lang country label for ${entry.slug}")
            }
        }
    }

    @Test
    fun `handles regional language tags and multi-country borders consistently`() {
        val iguazu = TopSightsCatalog.bySlug.getValue("iguazu-falls")
        assertEquals(listOf("ARG", "BRA"), iguazu.countryCodes)
        assertEquals("Wodospady Iguazu", TopSightsCatalog.localizedName(iguazu, "pl-PL"))
        assertEquals("Argentyna, Brazylia", TopSightsCatalog.localizedCountryLabel(iguazu, "pl_PL"))
        assertEquals("Cataratas do Iguaçu", TopSightsCatalog.localizedName(iguazu, "pt-BR"))
        assertEquals("Argentina, Brasil", TopSightsCatalog.localizedCountryLabel(iguazu, "pt-BR"))
        assertEquals("Iguazú Falls", TopSightsCatalog.localizedName(iguazu, "ja-JP"))

        val victoria = TopSightsCatalog.bySlug.getValue("victoria-falls")
        assertEquals(listOf("ZMB", "ZWE"), victoria.countryCodes)
        assertEquals("Sambia, Simbabwe", TopSightsCatalog.localizedCountryLabel(victoria, "de-AT"))
    }
}
