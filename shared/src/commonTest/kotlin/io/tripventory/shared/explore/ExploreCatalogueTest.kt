package io.tripventory.shared.explore

import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.SnapshotPoint
import io.tripventory.shared.offline.places.PlaceSnapshotCodec
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ExploreCatalogueTest {
    private val site = PlaceSnapshotEntryDto(
        "site", "ATTRACTION", "English",
        worldSetCodes = listOf("WORLD_UNESCO"),
        explore = ExploreMetadata(
            prominence = 42, countryIso3s = listOf("DEU", "POL"), unescoRef = "1", unescoKind = "CULTURAL",
            localizedNames = mapOf("pl" to "Łódź:\tport"),
            componentPoints = listOf(SnapshotPoint(51.0, 19.0)),
            profileVersion = "review", autoVisit = "AUTO"
        )
    )
    private val snapshot = PlaceSnapshotDto("edition", listOf(
        site, site.copy(geoEntityId = "closed", lifecycleStatus = "CLOSED"),
        site.copy(geoEntityId = "past", lifecycleStatus = "HISTORICAL"),
        PlaceSnapshotEntryDto("city", "CITY", "City")
    ), ExploreEdition(1, mapOf("1" to "CULTURAL")))

    @Test
    fun roundTripAndEligibility() {
        val copy = PlaceSnapshotCodec.decode(PlaceSnapshotCodec.encode(snapshot))!!
        assertEquals(snapshot, copy)
        for (locale in listOf("en", "pl-PL", "de", "es", "fr", "it", "pt")) {
            val place = ExploreCatalogue.from(copy, locale, profileVersion = "old")!!.places.single()
            assertEquals(if (locale == "pl-PL") "Łódź:\tport" else "English", place.name)
            assertEquals(AutoVisitMode.OFF, place.autoVisit)
            assertNull(place.primaryPoint)
            assertEquals(GeoPoint(51.0, 19.0), place.componentPoints.single())
            assertEquals(listOf("DEU", "POL"), place.countryIso3)
        }
        assertNull(ExploreCatalogue.from(copy, "en", "other"))
        assertNull(ExploreCatalogue.from(copy.copy(places = copy.places + site), "en"))
    }

    @Test
    fun officialKindsSurviveOfflineRoundTripWithoutReplacingAttractionCategory() {
        val entries = UnescoKind.entries.map { kind ->
            site.copy(
                geoEntityId = kind.name,
                categoryCode = "LANDMARK",
                worldSetCodes = listOf("WORLD_UNESCO", "WORLD_ICONS_250"),
                explore = site.explore!!.copy(unescoKind = kind.name, unescoRef = kind.name)
            )
        } + site.copy(geoEntityId = "unknown", explore = site.explore!!.copy(unescoRef = null, unescoKind = null))
        val edition = ExploreEdition(entries.size, UnescoKind.entries.associate { it.name to it.name })
        val decoded = PlaceSnapshotCodec.decode(PlaceSnapshotCodec.encode(PlaceSnapshotDto("kinds", entries, edition)))!!
        val places = ExploreCatalogue.from(decoded, "pl")!!.places.associateBy { it.id }
        for (kind in UnescoKind.entries) {
            val place = places.getValue(kind.name)
            assertEquals(kind, place.unescoKind)
            assertEquals("LANDMARK", place.categoryCode)
            assertEquals(listOf("WORLD_UNESCO", "WORLD_ICONS_250"), place.setCodes)
        }
        assertNull(places.getValue("unknown").unescoKind)
    }

    @Test
    fun withdrawnStandaloneRemainsInOfflineCopyWithoutEnteringAtlasRoster() {
        val withdrawn = site.copy(geoEntityId = "withdrawn", worldSetCodes = emptyList(),
            explore = site.explore!!.copy(unescoRef = null, unescoKind = null, cataloguePublished = false,
                localizedDescriptions = mapOf("en" to "A place", "pl" to "Miejsce")))
        val copy = PlaceSnapshotCodec.decode(PlaceSnapshotCodec.encode(snapshot.copy(places = snapshot.places + withdrawn)))!!
        assertEquals("ACTIVE", copy.places.last().lifecycleStatus)
        assertEquals("Miejsce", copy.places.last().explore!!.localizedDescriptions["pl"])
        assertEquals(listOf("site"), ExploreCatalogue.from(copy, "pl")!!.places.map { it.id })
    }

    @Test
    fun rejectsMissingOrWrongOfficialReferencesEvenWithMatchingCounts() {
        assertNull(ExploreCatalogue.from(snapshot.copy(places = emptyList()), "en"))
        assertNull(ExploreCatalogue.from(snapshot.copy(exploreEdition = null), "en"))
        assertNull(ExploreCatalogue.from(snapshot.copy(places = listOf(site.copy(explore = site.explore!!.copy(unescoRef = "2")))), "en"))
        assertNull(ExploreCatalogue.from(snapshot.copy(places = listOf(site.copy(explore = site.explore!!.copy(unescoKind = "NATURAL")))), "en"))
    }

    @Test
    fun rejectsMissingCuratedMembershipEvenWhenUnescoCoverageIsComplete() {
        val expected = snapshot.exploreEdition!!.copy(curatedIdsBySet = mapOf("WORLD_ICONS_250" to listOf("icon")))
        assertNull(ExploreCatalogue.from(snapshot.copy(exploreEdition = expected), "en"))
        val icon = site.copy(geoEntityId = "icon", worldSetCodes = listOf("WORLD_ICONS_250"),
            explore = site.explore!!.copy(unescoRef = null, unescoKind = null))
        val valid = snapshot.copy(places = snapshot.places + icon, exploreEdition = expected.copy(activeAttractionCount = 2))
        assertEquals(2, ExploreCatalogue.from(valid, "en")!!.places.size)
        assertNull(ExploreCatalogue.from(valid.copy(places = valid.places.map {
            if (it.geoEntityId == "icon") it.copy(worldSetCodes = emptyList()) else it
        }), "en"))
    }

    @Test
    fun unresolvedAliasBlocksTheEdition() {
        val conflict = site.copy(explore = site.explore!!.copy(aliasConflict = true))
        assertNull(ExploreCatalogue.from(snapshot.copy(places = listOf(conflict)), "en"))
    }

    @Test
    fun legacyRowsRemainSearchableUntilResync() {
        val legacy = snapshot.copy(places = listOf(site.copy(explore = null)), exploreEdition = null)
        // TVPL1 had 14 columns and no edition in its header.
        val (header, row) = PlaceSnapshotCodec.encode(legacy).trimEnd().split('\n')
        val encoded = header.replaceFirst("TVPL4", "TVPL1").substringBeforeLast('\t') + "\n" +
            row.substringBeforeLast('\t').substringBeforeLast('\t')
        assertEquals(legacy, PlaceSnapshotCodec.decode(encoded))
        assertNull(ExploreCatalogue.from(legacy, "en"))
    }
}
