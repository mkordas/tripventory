package io.tripventory.sets

import io.tripventory.sets.application.MicrostateKind
import io.tripventory.sets.application.WorldSetEntry
import io.tripventory.sets.application.WorldSetCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Pure World Sets tests (TV-231): shipped static data, referential integrity, locale coverage. No Spring, no Docker. */
class WorldSetCatalogTest {

    private val loader = WorldSetCatalogLoader()
    private val catalog by lazy { loader.catalog }
    private val territories by lazy { territoryIso3() }

    @Test
    fun `world capitals cover the 195 national capitals once each`() {
        assertEquals(WorldSetCatalogLoader.CAPITAL_COUNT, catalog.capitals.size)
        assertEquals(catalog.capitals.size, catalog.capitals.map { it.iso3 }.toSet().size, "one capital per country")
        assertTrue(catalog.capitals.all { it.name.isNotBlank() })
        assertEquals("Ciudad de la Paz", catalog.capitals.single { it.iso3 == "GNQ" }.name)
    }

    @Test
    fun `two countries cannot silently reuse the same capital id`() {
        val paris = catalog.capitals.single { it.iso3 == "FRA" }
        val invalid = catalog.copy(capitals = catalog.capitals.map {
            if (it.iso3 == "POL") it.copy(geonameId = paris.geonameId) else it
        })
        assertTrue(invalid.integrityErrors(territories).any {
            it == "Duplicate GeoNames capital id ${paris.geonameId}: FRA, POL"
        })
    }

    @Test
    fun `top cities 250 is a fixed editorial list without duplicates`() {
        assertEquals(WorldSetCatalogLoader.TOP_CITY_COUNT, catalog.topCities.size)
        assertEquals(catalog.topCities.size, catalog.topCities.map { it.iso3 to it.name }.toSet().size)
    }

    @Test
    fun `every set row references a known ISO 3166 country`() {
        val unknown = (catalog.capitals + catalog.topCities).map { it.iso3 }.filterNot { it in territories }
        assertEquals(emptyList<String>(), unknown.distinct())
    }

    @Test
    fun `microstates and enclaves reference known countries and their parents`() {
        assertTrue(catalog.microstates.all { it.iso3 in territories })
        val enclaves = catalog.microstates.filter { it.kind != MicrostateKind.MICROSTATE }
        assertTrue(enclaves.isNotEmpty())
        assertTrue(enclaves.all { it.enclaveOf != null && it.enclaveOf in territories })
        assertTrue(catalog.microstates.filter { it.kind == MicrostateKind.MICROSTATE }.all { it.enclaveOf == null })
        assertEquals(catalog.microstates.size, catalog.microstates.map { it.iso3 }.toSet().size)
    }

    @Test
    fun `san marino and vatican are both microstates and enclaves while lesotho is an enclave`() {
        val byIso = catalog.microstates.associateBy { it.iso3 }
        assertEquals("ITA", byIso.getValue("VAT").enclaveOf)
        assertEquals("ITA", byIso.getValue("SMR").enclaveOf)
        assertEquals(MicrostateKind.MICROSTATE_ENCLAVE, byIso.getValue("VAT").kind)
        assertEquals(MicrostateKind.MICROSTATE_ENCLAVE, byIso.getValue("SMR").kind)
        assertEquals("ZAF", byIso.getValue("LSO").enclaveOf)
    }

    @Test
    fun `every supported locale carries all set labels`() {
        WorldSetCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
            val labels = catalog.labelsByLanguage.getValue(lang)
            WorldSetCatalogLoader.LABEL_KEYS.forEach { key ->
                assertTrue(!labels[key].isNullOrBlank(), "missing '$key' for $lang")
            }
        }
    }

    @Test
    fun `the shipped catalogue has no integrity errors`() {
        assertEquals(emptyList<String>(), catalog.integrityErrors(territories))
    }

    @Test
    fun `integrity check reports an unknown country, a missing label and a short capital list`() {
        val broken = catalog.copy(
            capitals = catalog.capitals.drop(2) + io.tripventory.sets.application.WorldSetEntry("XXX", "Nowhere"),
            labelsByLanguage = catalog.labelsByLanguage + ("de" to emptyMap())
        )
        val errors = broken.integrityErrors(territories)
        assertTrue(errors.any { it.contains("Unknown country XXX") }, errors.toString())
        assertTrue(errors.any { it.contains("Expected 195 capitals") }, errors.toString())
        assertTrue(errors.any { it.contains("de.properties") }, errors.toString())
    }

    @Test
    fun `top cities parser rejects rows without exactly three columns`() {
        assertThrows<IllegalArgumentException> {
            WorldSetCatalogLoader.parseTopCitiesTsv("iso3\tcity\tgeoname_id\nAND\n")
        }
    }

    @Test
    fun `top cities parser allows pending ids`() {
        val rows = WorldSetCatalogLoader.parseTopCitiesTsv(
            "iso3\tcity\tgeoname_id\r\nPOL\tKraków\t756135\r\nPOL\tGdańsk\tPENDING"
        )
        assertEquals(756135L, rows[0].geonameId)
        assertNull(rows[1].geonameId)
        assertThrows<IllegalArgumentException> {
            WorldSetCatalogLoader.parseTopCitiesTsv("iso3\tcity\tgeoname_id\nPOL\tWarsaw\t0756135")
        }
    }

    @Test
    fun `pending top cities retain folded-name fallback`() {
        val pending = catalog.copy(topCities = listOf(WorldSetEntry("POL", "Kraków")))
        assertTrue(pending.isTopCity(setOf("POL"), emptySet(), setOf("Krakow")))
        assertFalse(pending.isTopCity(setOf("FRA"), emptySet(), setOf("Krakow")))
    }

    @Test
    fun `explicitly unresolved top cities never get name-only membership`() {
        val unresolved = catalog.copy(
            topCities = listOf(WorldSetEntry("ESP", "San Sebastian")),
            unresolvedIdentityReviews = setOf("ESP" to "San Sebastian"),
        )
        assertFalse(unresolved.isTopCity(setOf("ESP"), emptySet(), setOf("San Sebastian")))
        assertFalse(unresolved.isTopCity(setOf("ESP"), setOf(3110044L), setOf("San Sebastian")))
    }

    @Test
    fun `reviewed top cities qualify only by their pinned populated place identity`() {
        val cases = listOf(
            Triple("ESP", "San Sebastian", 3110044L),
            Triple("CHN", "Xi'an", 1790630L),
            Triple("CHN", "Guilin", 1809498L),
        )
        assertEquals(125, catalog.topCities.take(125).count { it.geonameId != null })
        cases.forEach { (iso3, name, pin) ->
            assertEquals(pin, catalog.topCities.single { it.iso3 == iso3 && it.name == name }.geonameId)
            assertTrue(catalog.isTopCity(setOf(iso3), setOf(pin), setOf("other spelling")))
            assertFalse(catalog.isTopCity(setOf("FRA"), setOf(pin), setOf(name)))
            assertFalse(catalog.isTopCity(setOf(iso3), emptySet(), setOf(name)))
        }
        assertFalse(catalog.isTopCity(setOf("ESP"), setOf(2511230L), setOf("San Sebastian")))
        for (namesake in listOf(1790631L, 1790633L, 2053185L, 8527333L, 1809496L)) {
            assertFalse(catalog.isTopCity(setOf("CHN"), setOf(namesake), setOf("Xi'an", "Guilin")))
        }
    }

    @Test
    fun `capitals tsv parser requires geoname id column`() {
        assertThrows<IllegalArgumentException> {
            WorldSetCatalogLoader.parseCapitalsTsv("iso3\tcapital\tgeoname_id\nPOL\tWarsaw\n")
        }
    }

    @Test
    fun `capitals parser cannot silently use a data row or reordered columns as the header`() {
        val row = "POL\tWarsaw\t756135"
        for (invalid in listOf(row, "iso3\tgeoname_id\tcapital\n$row")) {
            assertThrows<IllegalArgumentException> { WorldSetCatalogLoader.parseCapitalsTsv(invalid) }
        }
        assertEquals(756135L, WorldSetCatalogLoader.parseCapitalsTsv("iso3\tcapital\tgeoname_id\r\n$row").single().geonameId)
    }

    @Test
    fun `shipped country seals match TV-348 resolution and publish all 81 OK groups`() {
        assertEquals("2026-12-11", catalog.countrySealsEdition)
        assertEquals(81, catalog.countrySeals.size)
        assertEquals(81, catalog.publishedCountrySeals.size)
        val resolution = java.io.File("../docs/product/country-seals-resolution.tsv").readLines()
            .drop(1)
            .filter { it.isNotBlank() }
            .groupBy { it.split('\t')[0] }
        assertEquals(resolution.keys, catalog.publishedCountrySeals.map { it.slug }.toSet())
        catalog.publishedCountrySeals.forEach { seal ->
            val expectedMembers = resolution.getValue(seal.slug).map { it.split('\t')[1] }.toSet()
            assertEquals(expectedMembers, seal.memberIso3.toSet(), seal.slug)
            WorldSetCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
                assertTrue(!catalog.labelsByLanguage.getValue(lang)[seal.nameKey].isNullOrBlank(), "${seal.slug} $lang")
            }
        }
    }

    @Test
    fun `non-OK and withdrawn country seals are excluded from publishedCountrySeals`() {
        val sample = catalog.countrySeals.take(2)
        val modified = catalog.copy(
            countrySeals = listOf(
                sample[0].copy(status = "EXCEPTION"),
                sample[1].copy(withdrawn = true),
            )
        )
        assertTrue(modified.publishedCountrySeals.isEmpty())
    }

    @Test
    fun `integrity check rejects duplicate published country seal member sets and missing labels`() {
        val first = catalog.countrySeals[0]
        val second = catalog.countrySeals[1]
        val broken = catalog.copy(
            countrySeals = listOf(first, second.copy(memberIso3 = first.memberIso3)),
            labelsByLanguage = catalog.labelsByLanguage + (
                "fr" to catalog.labelsByLanguage.getValue("fr") - first.nameKey
            ),
        )
        val errors = broken.integrityErrors(territories)
        assertTrue(errors.any { it.contains("Duplicate published country seal member set") }, errors.toString())
        assertTrue(errors.any { it.contains(first.nameKey) && it.contains("fr.properties") }, errors.toString())
    }

    private fun territoryIso3(): Set<String> {
        val text = javaClass.classLoader.getResourceAsStream("catalogue/iso-territories.json")!!
            .use { String(it.readBytes(), Charsets.UTF_8) }
        val root = tools.jackson.module.kotlin.jacksonObjectMapper().readTree(text)
        val codes = mutableSetOf<String>()
        for (node in root.get("territories")) codes += node.get("isoAlpha3").asString()
        return codes
    }
}
