package io.tripventory.sights

import io.tripventory.geography.unesco.UnescoCatalogLoader
import io.tripventory.shared.domain.RarityTier
import io.tripventory.sights.application.AttractionAchievementCatalogLoader
import io.tripventory.sights.application.CuratedSightCatalogLoader
import io.tripventory.sights.application.milestoneTier
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test
import java.util.UUID

/** Pure resource tests for the approved attraction-achievement catalogue (TV-238): no database. */
class AttractionAchievementCatalogTest {
    private val sights = CuratedSightCatalogLoader()
    private val unesco = UnescoCatalogLoader()
    private val loader = AttractionAchievementCatalogLoader(sights, unesco)
    private val definitions = loader.definitions

    @Test
    fun `all approved entries load with copy in all seven locales`() {
        assertEquals(390, definitions.size)
        definitions.forEach { d ->
            assertEquals(CuratedSightCatalogLoader.SUPPORTED_LOCALES.toSet(), d.titles.keys, d.slug)
            assertEquals(CuratedSightCatalogLoader.SUPPORTED_LOCALES.toSet(), d.criteria.keys, d.slug)
            assertTrue((d.titles.values + d.criteria.values).all { it.isNotBlank() })
        }
    }

    @Test
    fun `collector arrival and experience edition keeps all eighteen exact criteria`() {
        val islandParents = setOf(
            "santorini", "crete", "sicily", "sardinia", "corsica", "mallorca", "malta", "gotland",
            "zanzibar", "south-island-nz",
        )
        assertEquals(islandParents, definitions.filter { it.slug == "sea-arrival" }.map { it.parentSlug }.toSet())
        val stageSlugs = setOf("milford-stage-one", "milford-stage-two", "milford-stage-three", "milford-stage-four")
        assertEquals(stageSlugs.map { "fiordland" to it }.toSet(), definitions
            .filter { it.slug.startsWith("milford-stage-") }.map { it.parentSlug to it.slug }.toSet())
        val namedExperience = setOf(
            "niagara-falls" to "total-eclipse-2024",
            "grossglockner" to "alpine-road",
            "lofoten" to "scenic-road",
            "fiordland" to "milford-road",
        )
        val experienceSlugs = namedExperience.map { it.second }.toSet()
        assertEquals(namedExperience, definitions.filter { it.slug in experienceSlugs }.map { it.parentSlug to it.slug }.toSet())
    }

    @Test
    fun `same achievement slug may repeat under different attractions but never within one`() {
        assertEquals(definitions.size, definitions.map { it.parentSlug to it.slug }.toSet().size)
        assertTrue(definitions.count { it.slug == "summit" } > 1)
    }

    @Test
    fun `parents resolve to canonical attraction ids`() {
        val curatedIds = sights.allEntries.associate { it.slug to it.geoEntityId }
        val links = unesco.curatedLinks.associate { it.unescoRef to it.slug }
        val ids = curatedIds + unesco.sites.associate { site ->
            "unesco-${site.unescoRef}" to (links[site.unescoRef]?.let { curatedIds.getValue(it) }
                ?: UnescoCatalogLoader.entityId(site.unescoRef))
        }
        definitions.forEach { assertEquals(ids.getValue(it.parentSlug), it.parentGeoEntityId) }
    }

    @Test
    fun `UNESCO parents follow the imported owner rather than assuming a generated UUID`() {
        val actual = UUID.randomUUID()
        val imported = unesco.sites.associate { it.unescoRef to UnescoCatalogLoader.entityId(it.unescoRef) } + ("640" to actual)
        val loaded = loader.load(imported)
        assertTrue(loaded.any { it.parentSlug == "unesco-640" && it.slug == "bailong-elevator" })
        loaded.filter { it.parentSlug == "unesco-640" }.forEach { assertEquals(actual, it.parentGeoEntityId) }
        assertThrows(IllegalArgumentException::class.java) { loader.load(imported - "640") }
    }

    @Test
    fun `canonical heritage parents retain all named subattractions and exact points`() {
        val sanJuan = definitions.filter { it.parentSlug == "unesco-266" }.associateBy { it.slug }
        assertEquals(setOf("la-fortaleza", "castillo-san-cristobal", "castillo-san-felipe-del-morro"), sanJuan.keys)
        assertTrue(sanJuan.values.all { it.latitude != null && it.longitude != null })
        assertEquals(3, sanJuan.values.map { it.latitude to it.longitude }.toSet().size)
        val qadisha = definitions.filter { it.parentSlug == "unesco-850" }.associateBy { it.slug }
        assertEquals(setOf("cedars-of-god-v3", "qadisha-valley-v3"), qadisha.keys)
        assertTrue(qadisha.values.all { it.tier == RarityTier.RARE })
        assertEquals(2, qadisha.values.map { it.latitude to it.longitude }.toSet().size)
    }

    @Test
    fun `standalone parents do not alter fixed set membership`() {
        val standalone = sights.standaloneEntries
        assertEquals(32, standalone.size)
        assertEquals("PEAK", standalone.single { it.slug == "jasna-chopok" }.categoryCode)
        assertTrue(standalone.none { parent -> sights.catalogs.any { set -> set.entries.any { it.geoEntityId == parent.geoEntityId } } })
        assertEquals(250, sights.catalog("WORLD_ICONS_250").entries.size)
        // Independent visits share their catalogue slug with research and need no synthetic badges.
        val withoutBadges = setOf(
            "antelope-canyon",
            "arco-via-ferrata-colodri",
            "bernina-railway",
            "bolzano-otzi-museum",
            "cima-capi-via-ferrata-fausto-susatti",
            "cima-sat-via-ferrata-dell-amicizia",
            "jasna-chopok",
            "lagazuoi-mine-tunnel",
            "madonna-della-corona",
            "malcesine-scaliger-castle",
            "mantua-camera-degli-sposi",
            "mantua-palazzo-te",
            "mausoleum-of-galla-placidia",
            "monte-albano-via-ferrata-marangoni",
            "parma-teatro-farnese",
            "pasubio-strada-delle-52-gallerie",
            "rio-sallagoni-via-ferrata",
            "venice-scuola-grande-di-san-rocco",
            "vicenza-teatro-olimpico",
        )
        assertEquals(withoutBadges, standalone.filter { parent ->
            definitions.none { it.parentGeoEntityId == parent.geoEntityId }
        }.map { it.slug }.toSet())
        assertEquals(listOf("CHE", "ITA"), standalone.single { it.slug == "bernina-railway" }.countryCodes)
        assertEquals(setOf("summit"), definitions.filter { it.parentSlug == "jungfrau" }.map { it.slug }.toSet())
        assertEquals(setOf("station", "sphinx-terrace", "ice-palace", "glacier-plateau"),
            definitions.filter { it.parentSlug == "jungfraujoch" }.map { it.slug }.toSet())
        standalone.filterNot { it.slug in withoutBadges }.forEach { parent ->
            assertTrue(definitions.any { it.parentGeoEntityId == parent.geoEntityId })
        }
        assertEquals(setOf("alauddin-lakes-v2", "kulikalon-lakes-v2", "chimtarga-pass"),
            definitions.filter { it.parentSlug == "fann-mountains" }.map { it.slug }.toSet())
    }

    @Test
    fun `Blue Mountain Peak has one published parent without rewriting the legacy criterion`() {
        val peak = definitions.single { it.slug == "blue-mountain-peak" }
        assertEquals("unesco-1356", peak.parentSlug)
        assertEquals("Reach the summit of Blue Mountain Peak via an open, authorised route.", peak.criteria.getValue("en"))
    }

    @Test
    fun `Le Morne hike belongs only to UNESCO 1259 and keeps its reviewed copy and point`() {
        val hike = definitions.single { it.slug.startsWith("le-morne-brabant") }
        assertEquals("unesco-1259", hike.parentSlug)
        assertEquals(UnescoCatalogLoader.entityId("1259"), hike.parentGeoEntityId)
        assertEquals(RarityTier.RARE, hike.tier)
        assertEquals(-20.4606, hike.latitude)
        assertEquals(57.3136, hike.longitude)
        assertEquals("Hike Le Morne Brabant with a guide for the view over the lagoon.", hike.criteria.getValue("en"))
        assertEquals("Wejdź z przewodnikiem na Le Morne Brabant dla widoku na lagunę.", hike.criteria.getValue("pl"))
        assertEquals(setOf("Le Morne Brabant"), hike.titles.values.toSet())
        assertTrue(sights.allEntries.none { it.slug == "le-morne-brabant" })
    }

    @Test
    fun `Sagarmatha is a separately confirmed Everest subattraction rather than a summit requirement`() {
        val park = definitions.single { it.parentSlug == "everest" && it.slug == "sagarmatha-national-park-v2" }
        val summit = definitions.single { it.parentSlug == "everest" && it.slug == "summit" }
        assertEquals(summit.parentGeoEntityId, park.parentGeoEntityId)
        assertEquals("Sagarmatha National Park", park.titles.getValue("en"))
        assertTrue(park.criteria.getValue("en").contains("Nepal"))
        assertTrue(park.criteria.getValue("en").contains("not required"))
        assertEquals(null, park.latitude)
        assertEquals(null, park.longitude)
    }

    @Test
    fun `weighted rarity keeps remote visits distinct from a city event`() {
        fun tier(parent: String, slug: String) = definitions.single { it.parentSlug == parent && it.slug == slug }.tier
        assertEquals(RarityTier.UNCOMMON, tier("doges-palace", "venice-carnival-v2"))
        assertEquals(RarityTier.RARE, tier("easter-island-moai", "tongariki-v2"))
        assertEquals(RarityTier.RARE, tier("unesco-1386", "milky-way-lagoon-v2"))
        assertEquals(RarityTier.RARE, tier("salar-de-uyuni", "salt-flat-v2"))
        assertEquals(RarityTier.EPIC, tier("salar-de-uyuni", "mirror-v2"))
        assertEquals(RarityTier.COMMON, tier("louvre", "mona-lisa"))
        assertThrows(IllegalArgumentException::class.java) { milestoneTier(6, 0, 0) }
        assertThrows(IllegalArgumentException::class.java) { milestoneTier(0, -1, 0) }
        assertThrows(IllegalArgumentException::class.java) { milestoneTier(0, 0, 6) }
    }

    @Test
    fun `difficulty tiers span the full range so TP reflects hardness`() {
        assertEquals(RarityTier.entries.toSet(), definitions.map { it.tier }.toSet())
        assertEquals(RarityTier.MYTHIC, definitions.single { it.parentSlug == "everest" && it.slug == "summit" }.tier)
        assertEquals(RarityTier.COMMON, definitions.single { it.parentSlug == "yellowstone" && it.slug == "old-faithful" }.tier)
    }

    @Test
    fun `exact map points are sane and the named Matterhorn spots are far apart`() {
        definitions.forEach { assertEquals(it.latitude == null, it.longitude == null, "${it.parentSlug}.${it.slug}") }
        assertTrue(definitions.count { it.latitude != null } >= 120)
        val matterhorn = definitions.filter { it.parentSlug == "matterhorn" }.associateBy { it.slug }
        val riffelsee = matterhorn.getValue("riffelsee-reflection")
        val italian = matterhorn.getValue("italian-side")
        assertTrue(riffelsee.latitude!! in 45.9..46.1 && riffelsee.longitude!! in 7.6..7.9)
        assertTrue(italian.latitude!! < riffelsee.latitude!!, "the Italian side lies south of the Swiss lakes")
        assertEquals(matterhorn.size, matterhorn.values.map { it.latitude to it.longitude }.toSet().size, "every Matterhorn spot has its own point")
    }
}
