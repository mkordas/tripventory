package io.tripventory.geography.application

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Referential-integrity checks for the generated UNESCO catalogue (TV-232). */
class UnescoManifestTest {
    private fun resource(path: String): List<String> =
        checkNotNull(javaClass.classLoader.getResourceAsStream(path)) { "missing $path" }
            .readBytes().toString(Charsets.UTF_8).lines().filter { it.isNotBlank() && !it.startsWith("#") }

    private val siteRows = resource("catalogue/sets/unesco-sites.tsv").map { it.split('\t') }
    private val sites = siteRows.drop(1)
    private val componentRows = resource("catalogue/sets/unesco-components.tsv").map { it.split('\t') }.drop(1)
    private val locales = listOf("en", "pl", "de", "es", "fr", "it", "pt")

    @Test
    fun theManifestListsAboutTwelveHundredUniqueProperties() {
        assertTrue(sites.size in 1_100..1_300, "unexpected property count ${sites.size}")
        assertEquals(sites.size, sites.map { it[0] }.toSet().size)
        assertTrue(siteRows.first() == listOf("unesco_ref", "wikidata_id", "latitude", "longitude", "country_codes", "city_geonames_id", "component_count"))
        assertTrue(sites.all { it.size == 7 })
        assertTrue(sites.all { Regex("Q[0-9]+").matches(it[1]) }, "wikidata_id must be a bare Q-id")
    }

    @Test
    fun coordinatesAreValidOrHonestlyBlank() {
        sites.forEach {
            if (it[2].isNotEmpty() || it[3].isNotEmpty()) {
                assertTrue(it[2].toDouble() in -90.0..90.0 && it[3].toDouble() in -180.0..180.0, "bad point for ${it[0]}")
            }
        }
        assertTrue(sites.count { it[2].isEmpty() } < 30, "too many properties without a point")
    }

    @Test
    fun countryCodesAreIsoAlpha3AndTransboundarySitesCarryEveryCountry() {
        val codes = sites.flatMap { it[4].split('|').filter(String::isNotEmpty) }
        assertTrue(codes.all { Regex("[A-Z]{3}").matches(it) })
        assertTrue(sites.count { it[4].contains('|') } >= 30, "transboundary sites missing")
        assertTrue(sites.count { it[4].isEmpty() } < 20)
    }

    @Test
    fun cityLinksAreNumericGeonamesIds() {
        val linked = sites.map { it[5] }.filter(String::isNotEmpty)
        assertTrue(linked.isNotEmpty() && linked.all { it.all(Char::isDigit) })
    }

    @Test
    fun componentsReferenceKnownPropertiesAndMatchTheirCounts() {
        val refs = sites.associate { it[0] to it[6].toInt() }
        componentRows.forEach {
            assertTrue(it[0] in refs, "orphan component ${it[1]}")
            assertTrue(it[1].startsWith(it[0] + "-"))
            assertTrue(it[2].toDouble() in -90.0..90.0 && it[3].toDouble() in -180.0..180.0)
        }
        val perRef = componentRows.groupingBy { it[0] }.eachCount()
        refs.forEach { (ref, n) -> assertEquals(n, perRef[ref] ?: 0, "component_count mismatch for $ref") }
        assertEquals(componentRows.size, componentRows.map { it[1] }.toSet().size)
    }

    @Test
    fun everyLocaleNamesNearlyEveryPropertyWithAnEnglishBase() {
        val refs = sites.map { it[0] }.toSet()
        locales.forEach { loc ->
            val keys = resource("catalogue/sets/unesco-i18n/$loc.properties")
                .map { it.substringBefore('=') }
            assertEquals(keys.size, keys.toSet().size, "duplicate keys in $loc")
            val named = keys.map { it.removePrefix("unesco.").removeSuffix(".name") }.toSet()
            assertTrue(refs.containsAll(named), "$loc names unknown properties")
            assertTrue(named.size >= refs.size - 20, "$loc leaves too many properties unnamed")
        }
    }
}
