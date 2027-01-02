package io.tripventory.sights

import io.tripventory.shared.resources.Utf8Properties
import io.tripventory.sights.application.CuratedSightCatalogLoader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.jacksonObjectMapper

/** Pure resource tests for the curated World Sets (TV-233): no database, no network. */
class WorldSetCatalogTest {
    private val loader = CuratedSightCatalogLoader()
    private val catalogs get() = loader.catalogs
    private fun resource(path: String) = javaClass.classLoader.getResourceAsStream(path)!!.readBytes()

    @Test
    fun `every curated set loads with unique codes ids and non-empty entries`() {
        assertEquals(
            listOf(
                "WORLD_ICONS_250", "WORLD_ISLANDS", "WORLD_NATIONAL_PARKS", "WORLD_PEAKS_VOLCANOES", "WORLD_WATERFALLS", "WORLD_CAVES",
                "WORLD_DESERTS", "WORLD_RIVERS_LONGEST_100", "WORLD_RIVERS_BEAUTIFUL", "WORLD_LAKES_LARGEST_100", "WORLD_LAKES_BEAUTIFUL",
            ),
            catalogs.map { it.collectionCode }
        )
        assertEquals(catalogs.size, catalogs.map { it.collectionId }.toSet().size)
        catalogs.forEach { catalog ->
            assertEquals(catalog.expectedCount, catalog.entries.size, "${catalog.collectionCode} manifest count")
            assertEquals((1..catalog.entries.size).toList(), catalog.entries.map { it.rank }, "${catalog.collectionCode} ranks")
        }
        assertEquals(250, loader.catalog("WORLD_ICONS_250").expectedCount, "World Icons is a complete fixed-size collection")
    }

    @Test
    fun `the retired 15 stub sights keep their ids and lead world icons`() {
        val icons = loader.catalog("WORLD_ICONS_250").entries
        val first = icons.take(15).map { it.slug }
        assertEquals(
            listOf(
                "machu-picchu", "petra", "taj-mahal", "angkor-wat", "colosseum", "iguazu-falls", "victoria-falls", "grand-canyon",
                "great-wall", "sagrada-familia", "acropolis", "pyramids-giza", "matterhorn", "torres-del-paine", "ha-long-bay"
            ),
            first
        )
        assertEquals(
            CuratedSightCatalogLoader.deterministicUuid("TRIPVENTORY_SIGHT:colosseum"),
            icons.first { it.slug == "colosseum" }.geoEntityId
        )
        assertEquals("Koloseum", icons.first { it.slug == "colosseum" }.localizedNames.getValue("pl"))
        assertEquals("Argentyna, Brazylia", icons.first { it.slug == "iguazu-falls" }.localizedCountryLabels.getValue("pl"))
    }

    @Test
    fun `every place has a name and description in all seven locales and a plausible point`() {
        catalogs.flatMap { it.entries }.forEach { e ->
            CuratedSightCatalogLoader.SUPPORTED_LOCALES.forEach { lang ->
                assertTrue(e.localizedNames.getValue(lang).isNotBlank(), "${e.slug} name $lang")
                assertTrue(e.localizedDescriptions.getValue(lang).isNotBlank(), "${e.slug} description $lang")
                assertTrue(e.localizedCountryLabels.getValue(lang).isNotBlank(), "${e.slug} country label $lang")
            }
            assertTrue(e.latitude in -90.0..90.0 && e.longitude in -180.0..180.0, e.slug)
        }
    }

    @Test
    fun `reviewed names and cross-border waterfall identity are explicit`() {
        val islands = loader.catalog("WORLD_ISLANDS").entries.associateBy { it.slug }
        assertEquals("Kuba", islands.getValue("cuba").localizedNames.getValue("pl"))
        assertEquals("Jeju", islands.getValue("jeju").localizedNames.getValue("pl"))
        assertEquals("Viti Levu", islands.getValue("fiji-viti-levu").localizedNames.getValue("pl"))
        val waterfalls = loader.catalog("WORLD_WATERFALLS").entries
        assertEquals(1, waterfalls.count { it.slug == "detian-falls" })
        assertTrue(waterfalls.none { it.slug == "ban-gioc" })
        assertEquals(listOf("CHN", "VNM"), waterfalls.single { it.slug == "detian-falls" }.countryCodes)
    }

    @Test
    fun `categories are valid place_detail codes and elevations are plausible`() {
        val allowed = setOf("LANDMARK", "PARK", "ISLAND", "PEAK", "VOLCANO", "WATERFALL", "CAVE", "GLACIER", "DESERT", "CANYON", "CAPE", "RIVER", "LAKE")
        catalogs.flatMap { it.entries }.forEach { e ->
            assertTrue(e.categoryCode in allowed, "${e.slug}: ${e.categoryCode}")
            e.elevationMeters?.let { assertTrue(it in -500..8849, "${e.slug} elevation $it") }
        }
        loader.catalog("WORLD_PEAKS_VOLCANOES").entries.filter { it.categoryCode == "PEAK" }
            .forEach { assertTrue(it.elevationMeters != null, "peak ${it.slug} needs an elevation") }
    }

    @Test
    fun `nature sets hold one category each and rivers and lakes keep their promises`() {
        fun set(code: String) = loader.catalog(code).entries
        mapOf(
            "WORLD_WATERFALLS" to "WATERFALL", "WORLD_CAVES" to "CAVE", "WORLD_DESERTS" to "DESERT",
            "WORLD_RIVERS_LONGEST_100" to "RIVER", "WORLD_RIVERS_BEAUTIFUL" to "RIVER",
            "WORLD_LAKES_LARGEST_100" to "LAKE", "WORLD_LAKES_BEAUTIFUL" to "LAKE",
        ).forEach { (code, category) ->
            // Two lakes keep their reviewed LANDMARK record; set membership is an additional facet.
            assertEquals(setOf(category), set(code).filter { it.slug !in setOf("dead-sea", "lake-titicaca") }.map { it.categoryCode }.toSet(), code)
        }
        assertEquals(45, listOf("WORLD_WATERFALLS", "WORLD_CAVES", "WORLD_DESERTS").sumOf { set(it).size })
        assertEquals(100, set("WORLD_RIVERS_LONGEST_100").size)
        assertEquals(100, set("WORLD_LAKES_LARGEST_100").size)
        assertEquals("Tamiza", set("WORLD_RIVERS_BEAUTIFUL").single { it.slug == "thames" }.localizedNames.getValue("pl"))
        assertEquals("caspian-sea", set("WORLD_LAKES_LARGEST_100").first().slug)
        assertTrue(set("WORLD_LAKES_LARGEST_100").any { it.slug == "lake-kariba" }, "reservoirs count as lakes")
        // One lake, one identity: the World Icons record is reused, never copied.
        assertEquals(
            loader.catalog("WORLD_ICONS_250").entries.single { it.slug == "lake-titicaca" }.geoEntityId,
            set("WORLD_LAKES_BEAUTIFUL").single { it.slug == "lake-titicaca" }.geoEntityId,
        )
    }

    @Test
    fun `shared places have consistent category and elevation across sets`() {
        val shared = catalogs.flatMap { it.entries }.groupBy { it.slug }.filterValues { it.size > 1 }
        shared.values.forEach { rows ->
            assertEquals(1, rows.map { it.categoryCode to it.elevationMeters }.toSet().size)
        }
    }

    @Test
    fun `every referenced country exists in the ISO territory catalogue`() {
        val territories = jacksonObjectMapper().readTree(resource("catalogue/iso-territories.json")).get("territories")
        val iso = (0 until territories.size()).map { territories.get(it).get("isoAlpha3").asString() }.toSet()
        val used = catalogs.flatMap { it.entries }.flatMap { it.countryCodes }.toSet()
        assertEquals(emptySet<String>(), used - iso)
    }

    @Test
    fun `a place shared by two sets is one canonical entity with identical facts`() {
        val bySlug = catalogs.flatMap { c -> c.entries.map { c.collectionCode to it } }.groupBy { it.second.slug }
        val shared = bySlug.filterValues { it.size > 1 }
        assertTrue(shared.containsKey("matterhorn") && shared.containsKey("iguazu-falls"))
        shared.values.forEach { rows ->
            assertEquals(1, rows.map { it.second.geoEntityId }.toSet().size)
            assertEquals(1, rows.map { Triple(it.second.latitude, it.second.longitude, it.second.countryCodes) }.toSet().size)
            assertEquals(rows.size, rows.map { it.second.catalogEntryId }.toSet().size, "entry ids must differ per set")
        }
    }

    @Test
    fun `the retired top-sights stub is gone and every set file stays under the static data limit`() {
        assertTrue(javaClass.classLoader.getResource("catalogue/top-sights.json") == null)
        listOf(
            "world-icons-250", "islands", "national-parks", "peaks-volcanoes", "waterfalls", "caves", "deserts",
            "rivers-longest-100", "rivers-beautiful", "lakes-largest-100", "lakes-beautiful",
        ).forEach { assertTrue(resource("catalogue/sets/$it.tsv").size < 512 * 1024, it) }
        val expectedSlugs = catalogs.flatMap { it.entries }.map { it.slug }.toSet()
        CuratedSightCatalogLoader.SUPPORTED_LOCALES.forEach { locale ->
            val props = Utf8Properties.parseStrict(String(resource("catalogue/sets-i18n/$locale.properties"), Charsets.UTF_8))
            assertTrue(props.size > 300, "$locale has ${props.size} keys")
            val localizedNameSlugs = props.keys
                .filter { it.endsWith(".name") && !it.startsWith("set.") }
                .map { it.removeSuffix(".name") }
                .toSet()
            assertEquals(expectedSlugs, localizedNameSlugs, "$locale must contain exactly the active place-name keys")
            val localizedDescriptionSlugs = props.keys
                .filter { it.endsWith(".description") && !it.startsWith("set.") }
                .map { it.removeSuffix(".description") }
                .toSet()
            assertEquals(expectedSlugs, localizedDescriptionSlugs, "$locale must contain every active place description")
        }
    }
}
