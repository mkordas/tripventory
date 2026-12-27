package io.tripventory.compose.explore.album

import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.PrivacyScopeDto
import io.tripventory.shared.api.PrivacyScopeSettingDto
import io.tripventory.shared.api.PrivacySettingsResponseDto
import io.tripventory.shared.api.PrivacyVisibilityDto
import io.tripventory.shared.domain.AppRoute
import io.tripventory.shared.domain.AppRoutes
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreCatalogue
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExploreQuery
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.InkState
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.WantEpisode
import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StampAlbumTest {

    @Test
    fun progressLabelsDistinguishEmptyTinyPartialAndComplete() {
        assertEquals("0%", albumProgressLabel(0, 0))
        assertEquals("0%", albumProgressLabel(0, 1488))
        assertEquals("<1%", albumProgressLabel(1, 1488))
        assertEquals("1%", albumProgressLabel(1, 100))
        assertEquals("99%", albumProgressLabel(1487, 1488))
        assertEquals("100%", albumProgressLabel(1488, 1488))
        assertEquals("99%", albumProgressLabel(Int.MAX_VALUE - 1, Int.MAX_VALUE))
        assertEquals(AlbumMilestone.ALMOST_COMPLETE, AlbumMilestone.highestFor(Int.MAX_VALUE - 1, Int.MAX_VALUE))
        assertNull(AlbumMilestone.highestFor(1, 1488))
    }


    private val eiffelId = "00000000-0000-0000-0000-000000000101"
    private val matterhornId = "00000000-0000-0000-0000-000000000102"
    private val tajId = "00000000-0000-0000-0000-000000000103"
    private val fujiId = "00000000-0000-0000-0000-000000000104"

    private fun sampleCatalogue(aliasIds: Set<String> = emptySet()): ExploreCatalogue {
        val snapshot = PlaceSnapshotDto(
            version = "2026-12-24",
            places = listOf(
                PlaceSnapshotEntryDto(
                    geoEntityId = eiffelId,
                    entityType = "ATTRACTION",
                    name = "Eiffel Tower",
                    latitude = 48.8584,
                    longitude = 2.2945,
                    categoryCode = "LANDMARK",
                    rarityTier = "COMMON",
                    worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
                    explore = ExploreMetadata(
                        prominence = 1,
                        countryIso3s = listOf("FRA"),
                        continentCodes = listOf("EU"),
                        artKey = "eiffel_tower",
                        unescoRef = "600",
                        unescoKind = "CULTURAL",
                    ),
                ),
                PlaceSnapshotEntryDto(
                    geoEntityId = matterhornId,
                    entityType = "ATTRACTION",
                    name = "Matterhorn",
                    latitude = 45.9763,
                    longitude = 7.6586,
                    categoryCode = "PEAK",
                    rarityTier = "RARE",
                    worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_PEAKS_VOLCANOES"),
                    explore = ExploreMetadata(
                        prominence = 2,
                        // Transboundary: Switzerland + Italy
                        countryIso3s = listOf("CHE", "ITA"),
                        continentCodes = listOf("EU"),
                        artKey = "matterhorn",
                    ),
                ),
                PlaceSnapshotEntryDto(
                    geoEntityId = tajId,
                    entityType = "ATTRACTION",
                    name = "Taj Mahal",
                    latitude = 27.1751,
                    longitude = 78.0421,
                    categoryCode = "MONUMENT",
                    rarityTier = "UNCOMMON",
                    worldSetCodes = listOf("WORLD_ICONS_250", "WORLD_UNESCO"),
                    explore = ExploreMetadata(
                        prominence = 3,
                        countryIso3s = listOf("IND"),
                        continentCodes = listOf("AS"),
                        artKey = "taj_mahal",
                        unescoRef = "252",
                        unescoKind = "CULTURAL",
                    ),
                ),
                PlaceSnapshotEntryDto(
                    geoEntityId = fujiId,
                    entityType = "ATTRACTION",
                    name = "Mount Fuji",
                    latitude = 35.3606,
                    longitude = 138.7274,
                    categoryCode = "VOLCANO",
                    rarityTier = "RARE",
                    worldSetCodes = listOf("WORLD_UNESCO", "WORLD_PEAKS_VOLCANOES"),
                    explore = ExploreMetadata(
                        prominence = 4,
                        countryIso3s = listOf("JPN"),
                        continentCodes = listOf("AS"),
                        artKey = "mount_fuji",
                        unescoRef = "1418",
                        unescoKind = "CULTURAL",
                    ),
                ),
            ),
            exploreEdition = ExploreEdition(
                activeAttractionCount = 4,
                unescoKindsByRef = mapOf("600" to "CULTURAL", "252" to "CULTURAL", "1418" to "CULTURAL"),
            ),
        )
        return requireNotNull(ExploreCatalogue.from(snapshot.copy(places = snapshot.places.map { row ->
            if (row.geoEntityId in aliasIds) row.copy(worldSetCodes = row.worldSetCodes + "UNESCO_SITES") else row
        }), "en"))
    }

    private fun sampleState(): ExploreState = ExploreState(
        footprintBeenIds = setOf(eiffelId, matterhornId),
        evidencesByPlace = mapOf(
            eiffelId to listOf(
                PlaceEvidence(
                    evidenceId = "ev-1",
                    placeId = eiffelId,
                    precision = EvidencePrecision.EXACT_DAY,
                    startDate = LocalDate(2024, 6, 15),
                    endDate = LocalDate(2024, 6, 15),
                ),
            ),
            matterhornId to listOf(
                PlaceEvidence(
                    evidenceId = "ev-2",
                    placeId = matterhornId,
                    precision = EvidencePrecision.MONTH,
                    startDate = LocalDate(2023, 8, 1),
                    endDate = LocalDate(2023, 8, 31),
                ),
            ),
        ),
        wantEpisodesByPlace = mapOf(
            tajId to listOf(
                WantEpisode(
                    episodeId = "want-1",
                    placeId = tajId,
                    wantedOn = LocalDate(2025, 1, 10),
                ),
            ),
        ),
    )

    @Test
    fun albumRoutesParseAndRoundTrip() {
        val id = "00000000-0000-4000-8000-000000000001"
        val profile = AppRoute.EntityCard(id, album = AppRoute.StampAlbum("set", "WORLD_UNESCO"))
        assertEquals(profile, AppRoutes.parse(AppRoutes.toHash(profile)))
        val editorial = profile.copy(entityId = "sight:matterhorn")
        assertEquals(editorial, AppRoutes.parse(AppRoutes.toHash(editorial)))
        assertEquals(AppRoute.EntityCard(id), AppRoutes.parse("#/explore/$id?album=set/../bad"))
        val routes = listOf(
            AppRoute.StampAlbum() to "#/explore/album",
            AppRoute.StampAlbum("country", "FRA") to "#/explore/album/country/FRA",
            AppRoute.StampAlbum("continent", "EU") to "#/explore/album/continent/EU",
            AppRoute.StampAlbum("set", "WORLD_UNESCO") to "#/explore/album/set/WORLD_UNESCO",
        )
        for ((route, expectedHash) in routes) {
            assertEquals(expectedHash, AppRoutes.toHash(route))
            assertEquals(route, AppRoutes.parse(expectedHash))
        }
        assertEquals(AppRoute.StampAlbum("country", "FRA"), AppRoutes.parse("#/explore/album/COUNTRY/fra"))
        assertEquals(AppRoute.StampAlbum(null, null), AppRoutes.parse("#/explore/album/invalid/FRA"))
        assertEquals(AppRoute.StampAlbum("country", null), AppRoutes.parse("#/explore/album/country/<bad>"))
    }

    @Test
    fun pageCountsMatchExploreIndexForCountryContinentAndSet() {
        val catalogue = sampleCatalogue()
        val state = sampleState()

        val scopes = listOf(
            AlbumScope(AlbumScopeKind.COUNTRY, "FRA"),
            AlbumScope(AlbumScopeKind.COUNTRY, "CHE"),
            AlbumScope(AlbumScopeKind.COUNTRY, "ITA"),
            AlbumScope(AlbumScopeKind.CONTINENT, "EU"),
            AlbumScope(AlbumScopeKind.CONTINENT, "AS"),
            AlbumScope(AlbumScopeKind.CONTINENT, "AN"),
            AlbumScope(AlbumScopeKind.SET, "WORLD_UNESCO"),
            AlbumScope(AlbumScopeKind.SET, "WORLD_ICONS_250"),
            AlbumScope(AlbumScopeKind.SET, "WORLD_PEAKS_VOLCANOES"),
        )
        for (scope in scopes) {
            val page = StampAlbumEngine.buildPage(catalogue, state, scope)
            val indexCounts = catalogue.index.query(ExploreQuery(filter = scope.toExploreFilter()), state).counts
            assertEquals(indexCounts.total, page.total, "total mismatch for $scope")
            assertEquals(indexCounts.been, page.inked, "inked mismatch for $scope")
            assertEquals(indexCounts.want, page.want, "want mismatch for $scope")
            assertEquals("2026-12-24", page.catalogueEdition)
        }
    }

    @Test
    fun transboundaryPlaceAppearsOnEachCountryPageAndCountsOnceInGlobalTotals() {
        val catalogue = sampleCatalogue()
        val state = sampleState()

        val swissPage = StampAlbumEngine.buildPage(catalogue, state, AlbumScope(AlbumScopeKind.COUNTRY, "CHE"))
        val italyPage = StampAlbumEngine.buildPage(catalogue, state, AlbumScope(AlbumScopeKind.COUNTRY, "ITA"))

        assertEquals(listOf(matterhornId), swissPage.items.map { it.place.id })
        assertEquals(listOf(matterhornId), italyPage.items.map { it.place.id })
        assertTrue(swissPage.items.single().isTransboundary)
        assertTrue(italyPage.items.single().isTransboundary)
        assertTrue(StampAlbumEngine.hasTransboundaryPlaces(catalogue))

        // Global totals count Matterhorn once (4 total places, 2 inked).
        val totals = StampAlbumEngine.globalTotals(catalogue, state)
        assertEquals(4, totals.total)
        assertEquals(2, totals.been)
        assertEquals(1, totals.want)
    }

    @Test
    fun identicalUnescoAliasIsNotASecondAlbumButDistinctMembershipIsPreserved() {
        val state = sampleState()
        fun codes(ids: Set<String>) = StampAlbumEngine.listPages(sampleCatalogue(ids), state, AlbumScopeKind.SET)
            .map { it.scope.normalizedCode }
        val equal = codes(setOf(eiffelId, tajId, fujiId))
        assertTrue("WORLD_UNESCO" in equal)
        assertFalse("UNESCO_SITES" in equal)
        assertTrue("TOP_1000_SIGHTS" in equal, "Zero-member pages stay accessible")
        assertTrue("UNESCO_SITES" in codes(setOf(eiffelId)), "Never silently discard a different membership")
    }

    @Test
    fun zeroMemberAndFullyInkedGoldSealPagesBehaveCorrectly() {
        val catalogue = sampleCatalogue()
        val state = sampleState()

        val antarctica = StampAlbumEngine.buildPage(catalogue, state, AlbumScope(AlbumScopeKind.CONTINENT, "AN"))
        assertEquals(0, antarctica.total)
        assertEquals(0, antarctica.inked)
        assertFalse(antarctica.isComplete)
        assertNull(antarctica.highestMilestone)
        assertTrue(antarctica.items.isEmpty())

        val europe = StampAlbumEngine.buildPage(catalogue, state, AlbumScope(AlbumScopeKind.CONTINENT, "EU"))
        assertEquals(2, europe.total)
        assertEquals(2, europe.inked)
        assertTrue(europe.isComplete)
        assertEquals(AlbumMilestone.COMPLETE, europe.highestMilestone)
        assertEquals(AlbumMilestone.entries.toSet(), europe.reachedMilestones)

        val showcase = StampAlbumEngine.completedShowcase(catalogue, state)
        assertTrue(showcase.any { it.scope == AlbumScope(AlbumScopeKind.CONTINENT, "EU") })
        assertTrue(showcase.any { it.scope == AlbumScope(AlbumScopeKind.COUNTRY, "FRA") })
        assertFalse(showcase.any { it.scope == AlbumScope(AlbumScopeKind.CONTINENT, "AN") })
    }

    @Test
    fun descriptiveMilestonesNeverClaimCompleteBeforeAllInked() {
        assertNull(AlbumMilestone.highestFor(0, 10))
        assertNull(AlbumMilestone.highestFor(2, 10))
        assertEquals(AlbumMilestone.QUARTER, AlbumMilestone.highestFor(25, 100))
        assertEquals(AlbumMilestone.HALF, AlbumMilestone.highestFor(50, 100))
        assertEquals(AlbumMilestone.THREE_QUARTERS, AlbumMilestone.highestFor(75, 100))
        assertEquals(AlbumMilestone.ALMOST_COMPLETE, AlbumMilestone.highestFor(90, 100))
        assertEquals(AlbumMilestone.ALMOST_COMPLETE, AlbumMilestone.highestFor(99, 100))
        assertEquals(AlbumMilestone.COMPLETE, AlbumMilestone.highestFor(100, 100))
        assertNull(AlbumMilestone.highestFor(0, 0))
    }

    @Test
    fun postmarkDatesScopedSearchAndCountryGroupingWork() {
        val catalogue = sampleCatalogue()
        val state = sampleState()

        val iconsPage = StampAlbumEngine.buildPage(
            catalogue = catalogue,
            state = state,
            scope = AlbumScope(AlbumScopeKind.SET, "WORLD_ICONS_250"),
        )
        val byId = iconsPage.items.associateBy { it.place.id }
        assertEquals("2024-06-15", byId[eiffelId]?.postmarkDate)
        assertEquals("Aug 2023", byId[matterhornId]?.postmarkDate)
        assertNull(byId[tajId]?.postmarkDate)
        assertEquals(InkState.WANT, byId[tajId]?.inkState)

        // Country grouping splits WORLD_ICONS_250 by country, placing transboundary Matterhorn in both CHE and ITA.
        val groupIso3s = iconsPage.countryGroups.map { it.iso3 }.toSet()
        assertEquals(setOf("FRA", "CHE", "ITA", "IND"), groupIso3s)

        // Collection-scoped search filters inside WORLD_ICONS_250 without changing page totals.
        val searched = StampAlbumEngine.buildPage(
            catalogue = catalogue,
            state = state,
            scope = AlbumScope(AlbumScopeKind.SET, "WORLD_ICONS_250"),
            searchQuery = "taj",
        )
        assertEquals(3, searched.total)
        assertEquals(2, searched.inked)
        assertEquals(listOf(tajId), searched.filteredItems.map { it.place.id })

        // Status filter inside set scope
        val missing = StampAlbumEngine.buildPage(
            catalogue = catalogue,
            state = state,
            scope = AlbumScope(AlbumScopeKind.SET, "WORLD_ICONS_250"),
            statusFilter = ExploreStatusFilter.NOT_BEEN,
        )
        assertEquals(listOf(tajId), missing.filteredItems.map { it.place.id })
    }

    @Test
    fun sharePayloadRespectsPrivacySettingsAndContainsNoCoordinates() {
        val catalogue = sampleCatalogue()
        val state = sampleState()
        val europe = StampAlbumEngine.buildPage(catalogue, state, AlbumScope(AlbumScopeKind.CONTINENT, "EU"))

        // Fail-closed ONLY_ME default
        val defaultPolicy = AlbumSharePolicy.evaluate(null)
        assertFalse(defaultPolicy.canShareExternally)
        assertFalse(defaultPolicy.allowPostmarkDates)

        val privatePayload = StampAlbumEngine.buildSharePayload(
            page = europe,
            title = "Europe",
            subtitle = "Stamp Album · Continent",
            milestoneLabel = "100% · Complete",
            policy = defaultPolicy,
        )
        assertFalse(privatePayload.includeDates)
        assertTrue(privatePayload.tiles.all { it.postmarkDate == null })
        val serialized = privatePayload.toString()
        assertFalse(serialized.contains("48.8584"), "Share payload must never contain latitude")
        assertFalse(serialized.contains("2.2945"), "Share payload must never contain longitude")
        assertFalse(serialized.contains("45.9763"), "Share payload must never contain latitude")

        // Explicit SHARE_LINK_SNAPSHOT allows external sharing and optional postmark dates
        val shareAllowedPolicy = AlbumSharePolicy.evaluate(
            PrivacySettingsResponseDto(
                defaultVisibility = PrivacyVisibilityDto.ONLY_ME,
                scopes = listOf(
                    PrivacyScopeSettingDto(
                        scope = PrivacyScopeDto.WRAPPED_SUMMARY,
                        visibility = PrivacyVisibilityDto.SHARE_LINK_SNAPSHOT,
                        shareLinkEligible = true,
                    ),
                ),
                activeSnapshots = emptyList(),
            ),
        )
        assertTrue(shareAllowedPolicy.canShareExternally)
        assertTrue(shareAllowedPolicy.allowPostmarkDates)

        val sharedPayload = StampAlbumEngine.buildSharePayload(
            page = europe,
            title = "Europe",
            subtitle = "Stamp Album · Continent",
            milestoneLabel = "100% · Complete",
            policy = shareAllowedPolicy,
            userHideDates = false,
        )
        assertTrue(sharedPayload.includeDates)
        assertEquals("2024-06-15", sharedPayload.tiles.first { it.placeName == "Eiffel Tower" }.postmarkDate)
    }
}
