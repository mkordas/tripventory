package io.tripventory.compose.explore

import androidx.compose.ui.unit.IntSize
import io.tripventory.shared.api.AirportSnapshotDto
import io.tripventory.shared.api.AirportSnapshotEntryDto
import io.tripventory.shared.offline.airports.AirportCatalogSync
import io.tripventory.shared.offline.airports.AirportLocalStore
import io.tripventory.shared.offline.airports.AirportOfflineCatalogue
import io.tripventory.shared.offline.airports.AirportSnapshotFetch
import kotlinx.coroutines.test.StandardTestDispatcher
import io.tripventory.shared.api.CandidatePreviewPlaceDto
import io.tripventory.shared.api.EditorialSightDto
import io.tripventory.shared.api.ExploreEdition
import io.tripventory.shared.api.ExploreMetadata
import io.tripventory.shared.api.PlaceSnapshotDto
import io.tripventory.shared.api.PlaceSnapshotEntryDto
import io.tripventory.shared.api.PublishedSightScore
import io.tripventory.shared.api.SightScore
import io.tripventory.shared.api.SightScoreStatus
import io.tripventory.shared.api.SnapshotPoint
import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.EvidencePrecision
import io.tripventory.shared.explore.ExploreSort
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.PlaceEvidence
import io.tripventory.shared.explore.GeoBounds
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.compose.explore.lens.huntLensCounts
import io.tripventory.shared.explore.MapNode
import io.tripventory.shared.explore.UnescoKind
import io.tripventory.shared.explore.WantEpisode
import io.tripventory.shared.offline.OfflineCacheStorage
import io.tripventory.shared.offline.OfflineExploreOverlay
import io.tripventory.shared.offline.places.PlaceCatalogSync
import io.tripventory.shared.offline.places.PlaceLocalStore
import io.tripventory.shared.offline.places.PlaceOfflineCatalogue
import io.tripventory.shared.offline.places.PlaceSnapshotFetch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

private class ExploreVmTestStorage : OfflineCacheStorage {
    private val map = linkedMapOf<String, String>()
    override fun getStringOrNull(key: String): String? = map[key]
    override fun putString(key: String, value: String) { map[key] = value }
    override fun remove(key: String) { map.remove(key) }
}

class ExploreViewModelTest {
    @Test
    fun `explicit airport layer hydrates missing catalogue and never caches false zero`() = runTest {
        val store = AirportLocalStore(ExploreVmTestStorage())
        var requests = 0
        val refreshStarted = CompletableDeferred<Unit>()
        val releaseRefresh = CompletableDeferred<Unit>()
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({
            requests++
            refreshStarted.complete(Unit)
            releaseRefresh.await()
            AirportSnapshotFetch.Updated(AirportSnapshotDto("v1", listOf(
                AirportSnapshotEntryDto("airport-krk", "KRK", name = "Krakow Airport",
                    latitude = 50.07, longitude = 19.78, lifecycleStatus = "ACTIVE")
            )))
        }, store), StandardTestDispatcher(testScheduler))
        val vm = ExploreViewModel("account-a")
        val (places, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(places, "en")
        vm.updateExploreSnapshot(ExploreStoreSnapshot(
            accountNamespace = "account-a", serverRevision = "rev-1", catalogueEdition = "v1",
            state = ExploreState(footprintBeenIds = setOf("p-eiffel")), freshness = ExploreFreshness.FRESH,
        ))
        vm.onMapSettled(GeoBounds.WORLD, 1)
        val before = vm.uiState.value
        assertEquals(6, before.displayedIds.size)
        assertEquals(6, before.viewportResult.counts.total)
        assertEquals(1, before.viewportResult.counts.been)
        fun assertAttractionsUnchanged() {
            val after = vm.uiState.value
            assertEquals(before.displayedIds, after.displayedIds)
            assertEquals(before.viewportResult, after.viewportResult)
            assertEquals(before.nodes, after.nodes)
            assertEquals(before.query, after.query)
        }
        vm.loadAirportLayer(catalogue)
        assertEquals(0, requests)
        vm.setDensityVisible(true)
        assertTrue(vm.uiState.value.densityVisible)
        assertAttractionsUnchanged()
        vm.setAirportLayerVisible(true)
        assertTrue(vm.uiState.value.airportLayerLoading)
        val hydration = launch { vm.loadAirportLayer(catalogue) }
        refreshStarted.await()
        assertAttractionsUnchanged()
        releaseRefresh.complete(Unit)
        hydration.join()
        assertEquals(1, requests)
        assertEquals(listOf("KRK"), vm.uiState.value.airportLayerPoints.map { it.iataCode })
        assertFalse(vm.uiState.value.airportLayerLoading)
        assertFalse(vm.uiState.value.airportLayerUnavailable)
        assertNotNull(vm.uiState.value.airportLayerVersion)
        assertAttractionsUnchanged()
        vm.setDensityVisible(false)
        assertFalse(vm.uiState.value.densityVisible)
        assertTrue(vm.uiState.value.airportLayerVisible)
        assertAttractionsUnchanged()
        vm.setAirportLayerVisible(false)
        assertAttractionsUnchanged()
        vm.setAirportLayerVisible(true)
        vm.loadAirportLayer(catalogue)
        assertEquals(1, requests, "A verified local snapshot must not cause another network request")
        assertAttractionsUnchanged()
    }

    @Test
    fun `offline unavailable airport layer does not cache zero and can retry`() = runTest {
        val store = AirportLocalStore(ExploreVmTestStorage())
        var requests = 0
        val catalogue = AirportOfflineCatalogue(store, AirportCatalogSync({
            requests++
            error("offline")
        }, store), StandardTestDispatcher(testScheduler))
        val vm = ExploreViewModel("account-b")
        vm.setAirportLayerVisible(true)
        vm.loadAirportLayer(catalogue)
        assertTrue(vm.uiState.value.airportLayerUnavailable)
        assertFalse(vm.uiState.value.airportLayerLoading)
        assertNull(vm.uiState.value.airportLayerVersion)
        vm.setAirportLayerVisible(false)
        vm.setAirportLayerVisible(true)
        vm.loadAirportLayer(catalogue)
        assertEquals(2, requests)
    }

    @Test
    fun `undo clear restores collection search and camera once without affecting another account`() {
        val vm = ExploreViewModel("account-a")
        vm.camera.updateViewport(IntSize(900, 600))
        vm.onViewportMeasured(900f)
        assertTrue(vm.applySystemSetScope("WORLD_ICONS_250", SetMemberFilter.MISSING))
        vm.setQueryText("Colosseum")
        vm.camera.moveTo(GeoPoint(41.89, 12.49), 8.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        val filtered = vm.uiState.value
        val center = vm.camera.center
        val zoom = vm.camera.zoom

        vm.clearFilters()
        assertTrue(vm.uiState.value.canUndoFilterClear)
        assertFalse(vm.uiState.value.hasActiveFilters)
        assertNull(ExploreViewModel("account-b").undoFilterClear())
        assertEquals("Colosseum", vm.undoFilterClear())
        assertEquals(filtered.query.filter, vm.uiState.value.query.filter)
        assertEquals(filtered.systemSetScope, vm.uiState.value.systemSetScope)
        assertEquals(SetMemberFilter.MISSING, vm.uiState.value.systemSetMemberFilter)
        assertEquals(center, vm.camera.center)
        assertEquals(zoom, vm.camera.zoom)
        assertFalse(vm.uiState.value.canUndoFilterClear)
        assertNull(vm.undoFilterClear())
    }

    @Test
    fun `a newer filter edit wins over undo`() {
        val vm = ExploreViewModel("account-a")
        vm.setQueryText("Paris")
        vm.clearFilters()
        vm.setQueryText("Rome")
        assertFalse(vm.uiState.value.canUndoFilterClear)
        assertNull(vm.undoFilterClear())
        assertEquals("Rome", vm.uiState.value.query.filter.queryText)
    }

    @Test
    fun `undo restores filters without overwriting newer view choices`() {
        val vm = ExploreViewModel("account-a")
        vm.setQueryText("Paris")
        vm.toggleUnescoBarVisible()
        vm.clearFilters()

        vm.setShowUnmapped(true)
        vm.toggleUnescoBarVisible()
        vm.toggleUnescoBarVisible()
        assertTrue(vm.uiState.value.canUndoFilterClear)
        assertTrue(vm.uiState.value.showUnmapped)
        assertFalse(vm.uiState.value.unescoBarVisible)

        assertEquals("Paris", vm.undoFilterClear())
        assertEquals("Paris", vm.uiState.value.query.filter.queryText)
        assertTrue(vm.uiState.value.showUnmapped)
        assertFalse(vm.uiState.value.unescoBarVisible)
        assertFalse(vm.uiState.value.canUndoFilterClear)
    }

    private fun attraction(
        id: String,
        name: String,
        lat: Double?,
        lon: Double?,
        prominence: Int,
        unescoRef: String? = null,
        unescoKind: UnescoKind? = null,
        componentPoints: List<SnapshotPoint> = emptyList(),
        worldSetCodes: List<String> = emptyList(),
    ): PlaceSnapshotEntryDto {
        val sets = buildList {
            addAll(worldSetCodes)
            if (unescoRef != null && "WORLD_UNESCO" !in this) add("WORLD_UNESCO")
        }
        return PlaceSnapshotEntryDto(
            geoEntityId = id,
            entityType = "ATTRACTION",
            name = name,
            countryName = "Testland",
            countryIso3 = "TST",
            lifecycleStatus = "ACTIVE",
            latitude = lat,
            longitude = lon,
            categoryCode = "LANDMARK",
            rarityTier = "RARE",
            worldSetCodes = sets,
            explore = ExploreMetadata(
                prominence = prominence,
                artKey = "art-$id",
                unescoKind = unescoKind?.name,
                countryIso3s = listOf("TST"),
                componentPoints = componentPoints,
                unescoRef = unescoRef,
            ),
        )
    }

    private fun validSnapshot(
        version: String,
        places: List<PlaceSnapshotEntryDto>,
    ): PlaceSnapshotDto {
        val activeAttractions = places.filter { it.entityType == "ATTRACTION" && it.lifecycleStatus == "ACTIVE" }
        val unescoMap = activeAttractions.mapNotNull { row ->
            val ref = row.explore?.unescoRef
            val kind = row.explore?.unescoKind
            if (ref != null && kind != null) ref to kind else null
        }.toMap()
        return PlaceSnapshotDto(
            version = version,
            places = places,
            exploreEdition = ExploreEdition(
                activeAttractionCount = activeAttractions.size,
                unescoKindsByRef = unescoMap,
            ),
        )
    }

    private fun testCatalogue(
        initialFetch: suspend (String?) -> PlaceSnapshotFetch,
    ): Pair<PlaceOfflineCatalogue, (suspend (String?) -> PlaceSnapshotFetch) -> Unit> {
        var handler = initialFetch
        val store = PlaceLocalStore(ExploreVmTestStorage())
        val sync = PlaceCatalogSync({ known -> handler(known) }, store)
        val catalogue = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)
        return catalogue to { next -> handler = next }
    }

    private fun basePlaces(): List<PlaceSnapshotEntryDto> = listOf(
        attraction("p-eiffel", "Eiffel Tower", 48.8584, 2.2945, prominence = 1, unescoRef = "600", unescoKind = UnescoKind.CULTURAL, worldSetCodes = listOf("WORLD_ICONS_250")),
        attraction("p-louvre", "Louvre Wing", 48.8606, 2.3376, prominence = 2),
        attraction("p-colosseum", "Colosseum", 41.8902, 12.4922, prominence = 3, worldSetCodes = listOf("WORLD_ICONS_250")),
        attraction("p-fjord", "Geiranger Fjord", 62.1008, 7.0940, prominence = 4, unescoRef = "1195", unescoKind = UnescoKind.NATURAL),
        attraction("p-kotor-mixed", "Ibiza Mixed Fjord", 38.9067, 1.4206, prominence = 5, unescoRef = "417", unescoKind = UnescoKind.MIXED),
        attraction("p-st-kilda", "St Kilda Mixed", 57.8167, -8.5833, prominence = 6, unescoRef = "387", unescoKind = UnescoKind.MIXED),
        attraction("p-unmapped", "Lost Atlantis Sanctuary", lat = null, lon = null, prominence = 7),
    )

    @Test
    fun `place tap opens marker preview without opening entity page`() = runTest {
        val place = MapNode.Place("p-preview", GeoPoint(48.8584, 2.2945))
        val vm = ExploreViewModel("acct-preview")

        val outcome = vm.onMapNodeTapped(place)

        assertTrue(outcome is ExploreNodeTapOutcome.ShowPreview)
        assertEquals("p-preview", vm.uiState.value.selectedPlaceId)
    }

    @Test
    fun `list counts and map counting nodes agree across zooms and ink states`() = runTest {
        val places = basePlaces()
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-parity")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")

        val state = ExploreState(
            footprintBeenIds = setOf("p-eiffel", "p-fjord"),
            wantEpisodesByPlace = mapOf(
                "p-louvre" to listOf(WantEpisode("w-louvre", "p-louvre", LocalDate(2026, 2, 1))),
                "p-fjord" to listOf(WantEpisode("w-fjord", "p-fjord", LocalDate(2026, 3, 1))),
            ),
        )
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-parity",
                state = state,
                serverRevision = "rev-1",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.FRESH,
            )
        )

        vm.onMapSettled(GeoBounds.WORLD, 16)
        assertEquals(6, vm.uiState.value.nodes.size, "Every place is on the map until the traveller narrows it")
        vm.setShowAllPins(false)
        val visited = vm.uiState.value
        assertEquals(6, visited.displayedIds.size)
        assertEquals(setOf("p-eiffel", "p-fjord"), visited.nodes.map { (it as MapNode.Place).id }.toSet())
        vm.setShowAllPins(true)
        assertEquals(visited.viewportResult, vm.uiState.value.viewportResult)
        for (zoom in listOf(1, 6, 12, 16)) {
            vm.onMapSettled(GeoBounds.WORLD, zoom)
            val ui = vm.uiState.value
            val expectedIds = ui.viewportResult.mappedIds
            assertEquals(6, expectedIds.size, "Only mappable places should count in viewport at zoom $zoom")
            val seen = setOf("p-eiffel", "p-fjord")
            assertEquals(expectedIds.filterNot { it in seen } + expectedIds.filter { it in seen }, ui.displayedIds)

            var nodeTotal = 0
            var nodeBeen = 0
            var nodeWant = 0
            val coveredIds = mutableListOf<String>()
            for (node in ui.nodes) {
                when (node) {
                    is MapNode.Place -> {
                        coveredIds += node.id
                        nodeTotal += 1
                        val ink = state.inkStateOf(node.id)
                        if (ink == io.tripventory.shared.explore.InkState.INKED || ink == io.tripventory.shared.explore.InkState.GO_AGAIN) nodeBeen++
                        if (ink == io.tripventory.shared.explore.InkState.WANT || ink == io.tripventory.shared.explore.InkState.GO_AGAIN) nodeWant++
                    }
                    is MapNode.Cluster -> {
                        coveredIds += node.memberIds
                        nodeTotal += node.total
                        nodeBeen += node.been
                        nodeWant += node.want
                    }
                }
            }
            assertEquals(ui.viewportResult.mappedCounts.total, nodeTotal, "Total mismatch at zoom $zoom")
            assertEquals(ui.viewportResult.mappedCounts.been, nodeBeen, "Been mismatch at zoom $zoom")
            assertEquals(ui.viewportResult.mappedCounts.want, nodeWant, "Want mismatch at zoom $zoom")
            assertEquals(expectedIds.size, coveredIds.size, "No duplicate or missing nodes at zoom $zoom")
            assertEquals(expectedIds.toSet(), coveredIds.toSet(), "Covered node IDs must equal mappedIds at zoom $zoom")
        }
    }

    @Test
    fun `unmapped entries are omitted from map nodes and visible in toggle and global list`() = runTest {
        val places = basePlaces()
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-unmapped")
        vm.camera.updateViewport(IntSize(600, 480), 1f)
        vm.loadCatalogue(cat, "en")
        vm.onMapSettled(GeoBounds.WORLD, 2)

        val defaultState = vm.uiState.value
        assertEquals(listOf("p-unmapped"), defaultState.viewportResult.unmappedIds)
        assertEquals(1, defaultState.viewportResult.unmappedCounts.total)
        assertFalse("p-unmapped" in defaultState.displayedIds)
        assertFalse(defaultState.nodes.any { node ->
            when (node) {
                is MapNode.Place -> node.id == "p-unmapped"
                is MapNode.Cluster -> "p-unmapped" in node.memberIds
            }
        })

        vm.setShowUnmapped(true)
        assertEquals(listOf("p-unmapped"), vm.uiState.value.displayedIds)

        vm.setMapHidden(true)
        val hiddenMapState = vm.uiState.value
        assertTrue(hiddenMapState.isGlobalListScope)
        assertFalse(hiddenMapState.showUnmapped)
        assertTrue("p-unmapped" in hiddenMapState.displayedIds)
        assertTrue(hiddenMapState.nodes.isEmpty())

        vm.setMapHidden(false)
        vm.setSheetStop(ExploreSheetStop.FULL)
        val fullSheetState = vm.uiState.value
        assertFalse(fullSheetState.isGlobalListScope)
        assertFalse("p-unmapped" in fullSheetState.displayedIds)
        vm.setShowUnmapped(true)
        assertEquals(listOf("p-unmapped"), vm.uiState.value.displayedIds)
    }

    @Test
    fun `serial UNESCO property inside viewport via component counts once and centers on visible component`() = runTest {
        val serial = attraction(
            id = "p-serial",
            name = "Primeval Beech Forests",
            lat = 10.0,
            lon = 10.0,
            prominence = 8,
            unescoRef = "1133",
            unescoKind = UnescoKind.NATURAL,
            componentPoints = listOf(SnapshotPoint(49.1, 22.4), SnapshotPoint(50.0, 20.0)),
        )
        val outside = attraction("p-far", "Far Sight", lat = -33.86, lon = 151.21, prominence = 9)
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v-serial", listOf(serial, outside))) }
        val vm = ExploreViewModel("acct-serial")
        vm.setShowAllPins(true)
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")

        val europeBounds = GeoBounds(south = 45.0, west = 18.0, north = 53.0, east = 25.0)
        vm.onMapSettled(europeBounds, 6)

        val ui = vm.uiState.value
        assertEquals(listOf("p-serial"), ui.viewportResult.mappedIds)
        assertEquals(1, ui.viewportResult.mappedCounts.total)
        val node = ui.nodes.single() as MapNode.Place
        assertEquals("p-serial", node.id)
        val anchor = assertNotNull(node.anchor)
        assertTrue(abs(anchor.lat - 49.1) < 0.001)
        assertTrue(abs(anchor.lon - 22.4) < 0.001)

        vm.selectPlaceAndCenter("p-serial")
        assertTrue(abs(vm.camera.center.lat - 49.1) < 0.01)
        assertTrue(abs(vm.camera.center.lon - 22.4) < 0.01)
    }

    @Test
    fun `world view separates landmarks even inside a single legacy grid cell`() = runTest {
        val places = listOf(
            attraction("a", "Arch", lat = 0.0, lon = 3.0, prominence = 1, unescoRef = "600", unescoKind = UnescoKind.CULTURAL),
            attraction("b", "Bridge", lat = 0.0, lon = 16.0, prominence = 2).let {
                it.copy(explore = it.explore?.copy(artKey = null))
            },
            attraction("c", "Castle", lat = 0.0, lon = 17.0, prominence = 3),
        )
        val (catalogue, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v-grid", places)) }
        val vm = ExploreViewModel("grid")
        vm.setShowAllPins(true)
        vm.loadCatalogue(catalogue, "en")
        vm.onMapSettled(GeoBounds.WORLD, 1)
        val nodes = vm.uiState.value.nodes
        assertEquals("a", nodes.filterIsInstance<MapNode.Place>().single().id)
        val cluster = nodes.filterIsInstance<MapNode.Cluster>().single()
        assertEquals(setOf("b", "c"), cluster.memberIds.toSet())
        assertEquals("c", cluster.topPlaceId, "A nearby illustrated landmark represents the group")
    }

    @Test
    fun `maximum zoom collision opens overlap cluster member list and dismisses cleanly`() = runTest {
        val a = attraction("p-col-a", "Monument A", lat = 48.8566, lon = 2.3522, prominence = 1, unescoRef = "600", unescoKind = UnescoKind.CULTURAL)
        val b = attraction("p-col-b", "Monument B", lat = 48.856601, lon = 2.352201, prominence = 2)
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v-overlap", listOf(a, b))) }
        val vm = ExploreViewModel("acct-overlap")
        vm.setShowAllPins(true)
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")

        vm.camera.moveTo(GeoPoint(48.8566, 2.3522), 18.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)

        val cluster = vm.uiState.value.nodes.filterIsInstance<MapNode.Cluster>().single()
        assertTrue(cluster.isOverlap)
        assertEquals(setOf("p-col-a", "p-col-b"), cluster.memberIds.toSet())

        val outcome = vm.onMapNodeTapped(cluster)
        assertTrue(outcome is ExploreNodeTapOutcome.ShowOverlap)
        assertEquals(cluster, vm.uiState.value.overlapCluster)
        assertEquals("p-col-a", vm.uiState.value.selectedPlaceId)

        vm.onMapNodeTapped(cluster)
        assertEquals("p-col-b", vm.uiState.value.selectedPlaceId)
        vm.onMapNodeTapped(cluster)
        assertEquals("p-col-a", vm.uiState.value.selectedPlaceId)

        vm.dismissOverlap()
        assertNull(vm.uiState.value.overlapCluster)
    }

    @Test
    fun `antimeridian bounds include places on both sides in list and map nodes`() = runTest {
        val fiji = attraction("p-fiji", "Levuka Port", lat = -17.68, lon = 178.83, prominence = 1, unescoRef = "1399", unescoKind = UnescoKind.CULTURAL)
        val samoa = attraction("p-samoa", "Fagatele", lat = -14.36, lon = -178.12, prominence = 2)
        val paris = attraction("p-paris", "Eiffel Tower", lat = 48.8584, lon = 2.2945, prominence = 3)
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v-pacific", listOf(fiji, samoa, paris))) }
        val vm = ExploreViewModel("acct-pacific")
        vm.setShowAllPins(true)
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")

        val antimeridian = GeoBounds(south = -25.0, west = 170.0, north = 0.0, east = -170.0)
        assertTrue(antimeridian.crossesAntimeridian)
        vm.onMapSettled(antimeridian, 4)

        val ui = vm.uiState.value
        assertEquals(setOf("p-fiji", "p-samoa"), ui.viewportResult.mappedIds.toSet())
        val nodeIds = ui.nodes.flatMap { node ->
            when (node) {
                is MapNode.Place -> listOf(node.id)
                is MapNode.Cluster -> node.memberIds
            }
        }.toSet()
        assertEquals(setOf("p-fiji", "p-samoa"), nodeIds)
    }

    @Test
    fun `offline catalogue mount never fetches and reconnect revalidates the saved edition`() = runTest {
        var calls = 0
        var online = false
        val (cat, _) = testCatalogue {
            calls++
            PlaceSnapshotFetch.Updated(validSnapshot("v$calls", basePlaces()))
        }
        val vm = ExploreViewModel("acct-offline-catalogue")
        vm.loadCatalogue(cat, "en", canRefresh = { online })
        assertEquals(0, calls)
        assertNull(vm.uiState.value.catalogue)
        assertTrue(vm.uiState.value.catalogueOffline)
        assertFalse(vm.uiState.value.catalogueLoading)

        online = true
        vm.loadCatalogue(cat, "en", canRefresh = { online })
        assertEquals(1, calls)
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)

        online = false
        vm.loadCatalogue(cat, "en", forceRefresh = true, canRefresh = { online })
        assertEquals(1, calls)
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueOffline)
        assertFalse(vm.uiState.value.catalogueFresh)

        online = true
        vm.loadCatalogue(cat, "en", canRefresh = { online })
        assertEquals(2, calls)
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
    }

    @Test
    fun `forced reconnect queued behind a cancelled catalogue refresh is not dropped`() = runTest {
        val gate = CompletableDeferred<PlaceSnapshotFetch>()
        var calls = 0
        val (cat, _) = testCatalogue {
            calls++
            if (calls == 1) gate.await() else PlaceSnapshotFetch.Updated(validSnapshot("v2", basePlaces()))
        }
        val vm = ExploreViewModel("acct-queued-reconnect")
        val first = launch(start = CoroutineStart.UNDISPATCHED) { vm.loadCatalogue(cat, "en", canRefresh = { true }) }
        assertEquals(1, calls)
        val reconnect = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(cat, "en", forceRefresh = true, canRefresh = { true })
        }
        assertEquals(1, calls)
        first.cancel()
        first.join()
        reconnect.join()
        assertEquals(2, calls)
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
    }

    @Test
    fun `queued force after cached-only load cannot reuse an old confirmation`() = runTest {
        val store = PlaceLocalStore(ExploreVmTestStorage())
        var calls = 0
        val sync = PlaceCatalogSync({ _ ->
            calls++
            PlaceSnapshotFetch.Updated(validSnapshot("v$calls", basePlaces()))
        }, store)
        val immediate = PlaceOfflineCatalogue(store, sync, dispatcher = Dispatchers.Unconfined)
        val queued = PlaceOfflineCatalogue(store, sync, dispatcher = StandardTestDispatcher(testScheduler))
        val vm = ExploreViewModel("acct-queued-warm-force")
        vm.loadCatalogue(immediate, "en", canRefresh = { true })
        assertEquals(1, calls)
        val cachedOnly = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(queued, "en", canRefresh = { true })
        }
        val forced = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(queued, "en", forceRefresh = true, canRefresh = { true })
        }
        cachedOnly.join()
        forced.join()
        assertEquals(2, calls)
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
    }

    @Test
    fun `loads only validated exploreCatalogue and retains previous valid copy on refresh failure or incomplete edition`() = runTest {
        val legacyOnly = PlaceSnapshotDto(version = "v-legacy", places = basePlaces(), exploreEdition = null)
        val (cat, setFetch) = testCatalogue { PlaceSnapshotFetch.Updated(legacyOnly) }
        val vm = ExploreViewModel("acct-edition")
        vm.loadCatalogue(cat, "en")
        assertNull(vm.uiState.value.catalogue, "Snapshots without ExploreEdition must not be loaded into map view")

        val v1 = validSnapshot("v1", basePlaces())
        setFetch { PlaceSnapshotFetch.Updated(v1) }
        vm.loadCatalogue(cat, "en", forceRefresh = true)
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)

        // Network failure retains previous validated v1 copy and labels offline
        setFetch { error("offline timeout") }
        vm.loadCatalogue(cat, "en", forceRefresh = true)
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueOffline)
        assertFalse(vm.uiState.value.catalogueFresh)

        // Incomplete replacement edition retains previous validated v1 copy
        val incompleteV2 = PlaceSnapshotDto(
            version = "v2-bad",
            places = basePlaces(),
            exploreEdition = ExploreEdition(activeAttractionCount = 999, unescoKindsByRef = emptyMap()),
        )
        setFetch { PlaceSnapshotFetch.Updated(incompleteV2) }
        vm.loadCatalogue(cat, "en", forceRefresh = true)
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        assertNotNull(vm.uiState.value.catalogueError)
    }

    @Test
    fun `UNESCO browse preserves search query and clearing search restores prior camera`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-unesco")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        val overviewZoom = vm.camera.zoom
        val overviewCenter = vm.camera.center

        vm.setQueryText("Fjord")
        assertTrue(vm.camera.zoom > overviewZoom || vm.camera.center != overviewCenter)

        vm.applyUnescoBrowse(UnescoKind.MIXED)
        var ui = vm.uiState.value
        assertEquals("Fjord", ui.query.filter.queryText)
        assertEquals(setOf(UnescoKind.MIXED), ui.query.filter.unescoKinds)
        assertTrue(ui.unescoBarVisible)
        assertEquals(listOf("p-kotor-mixed"), ui.viewportResult.ids)

        vm.setUnescoKinds(emptySet())
        ui = vm.uiState.value
        assertEquals("Fjord", ui.query.filter.queryText)
        assertTrue(ui.query.filter.unescoKinds.isEmpty())
        assertEquals(setOf("p-fjord", "p-kotor-mixed"), ui.viewportResult.ids.toSet())

        vm.setQueryText("")
        assertTrue(abs(vm.camera.zoom - overviewZoom) < 0.01)
    }

    @Test
    fun `selection survives a matching query and closes when a new filter excludes it`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-preview-filter")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.selectPlace("p-fjord")
        vm.setQueryText("Fjord")
        assertEquals("p-fjord", vm.uiState.value.selectedPlaceId)

        vm.applyUnescoBrowse(UnescoKind.MIXED)
        assertEquals(listOf("p-kotor-mixed"), vm.uiState.value.viewportResult.ids)
        assertNull(vm.uiState.value.selectedPlaceId)
    }

    @Test
    fun `preview observes status membership when unchanged history becomes authoritative`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        for ((status, expected) in listOf(
            ExploreStatusFilter.BEEN to null,
            ExploreStatusFilter.NOT_BEEN to "p-fjord",
        )) {
            val vm = ExploreViewModel("acct-preview-status")
            vm.camera.updateViewport(IntSize(900, 560), 1f)
            vm.onViewportMeasured(900f)
            vm.loadCatalogue(cat, "en")
            vm.selectPlace("p-fjord")
            vm.setStatus(status)
            val pending = vm.uiState.value
            assertTrue(pending.statusFilterPending)
            assertEquals("p-fjord", pending.selectedPlaceId)

            vm.updateExploreSnapshot(pending.stateSnapshot.copy(
                serverRevision = "first-authoritative",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.FRESH,
            ))

            val resolved = vm.uiState.value
            assertFalse(resolved.statusFilterPending)
            assertEquals(pending.stateSnapshot.state, resolved.stateSnapshot.state)
            assertEquals(expected, resolved.selectedPlaceId)
        }
    }

    @Test
    fun `catalogue refresh closes a removed preview without changing the active filter`() = runTest {
        val places = basePlaces()
        val (cat, setFetch) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-preview-refresh")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.setQueryText("Fjord")
        vm.selectPlace("p-fjord")

        setFetch { PlaceSnapshotFetch.Updated(validSnapshot("v2", places.filterNot { it.geoEntityId == "p-fjord" })) }
        vm.loadCatalogue(cat, "en", forceRefresh = true)

        assertEquals("Fjord", vm.uiState.value.query.filter.queryText)
        assertTrue("p-fjord" !in vm.uiState.value.viewportResult.ids)
        assertNull(vm.uiState.value.selectedPlaceId)
    }

    @Test
    fun `selection and camera persist across detail navigation and viewport resyncs while accounts stay isolated`() = runTest {
        ExploreViewModelStore.clear()
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vmA = ExploreViewModelStore.getOrCreate("acct-a")
        vmA.camera.updateViewport(IntSize(400, 300), 1f)
        vmA.onViewportMeasured(400f)
        vmA.loadCatalogue(cat, "en")

        vmA.selectPlaceAndCenter("p-colosseum")
        val zoomedCenter = vmA.camera.center
        val zoomedLevel = vmA.camera.zoom
        assertTrue(zoomedLevel >= 5.0)
        assertEquals("p-colosseum", vmA.uiState.value.selectedPlaceId)

        // Direct open updates selected ID without overriding camera
        vmA.selectPlace("p-eiffel")
        assertEquals("p-eiffel", vmA.uiState.value.selectedPlaceId)
        assertEquals(zoomedCenter, vmA.camera.center)

        // Same-width height change (e.g. sheet PEEK <-> HALF) resyncs visibleBounds without resetting zoom
        vmA.camera.updateViewport(IntSize(400, 180), 1f)
        vmA.onViewportMeasured(400f)
        assertEquals(zoomedLevel, vmA.camera.zoom)
        assertEquals(vmA.camera.visibleBounds, vmA.uiState.value.query.bounds)

        // Same account reuses state; different account isolates cleanly
        val sameVmA = ExploreViewModelStore.getOrCreate("acct-a")
        assertSame(vmA, sameVmA)
        assertEquals("p-eiffel", sameVmA.uiState.value.selectedPlaceId)

        val vmB = ExploreViewModelStore.getOrCreate("acct-b")
        assertNotEquals(vmA, vmB)
        assertNull(vmB.uiState.value.selectedPlaceId)
        assertNull(vmB.uiState.value.query.filter.queryText)

        vmA.selectPlace(null)
        assertNull(vmA.uiState.value.selectedPlaceId)
        assertEquals(zoomedCenter, vmA.camera.center)
        assertEquals(zoomedLevel, vmA.camera.zoom)
        ExploreViewModelStore.clear()
    }

    @Test
    fun `opening Dream Map from an expanded phone sheet shows the map`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-dream-full-sheet")
        vm.camera.updateViewport(IntSize(390, 208), 1f)
        vm.onViewportMeasured(390f)
        vm.loadCatalogue(cat, "en")
        vm.setSheetStop(ExploreSheetStop.FULL)

        vm.toggleDreamMapLens()

        val ui = vm.uiState.value
        assertTrue(ui.dreamMapActive)
        assertFalse(ui.mapHidden)
        assertEquals(ExploreSheetStop.HALF, ui.sheetStop)
        assertEquals(ExploreStatusFilter.WANT, ui.query.filter.status)
    }

    @Test
    fun `selecting a row from FULL sheet stop drops back to HALF and centres map`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-sheet-center")
        vm.camera.updateViewport(IntSize(390, 208), 1f)
        vm.onViewportMeasured(390f)
        vm.loadCatalogue(cat, "en")

        vm.setSheetStop(ExploreSheetStop.FULL)
        assertEquals(ExploreSheetStop.FULL, vm.uiState.value.sheetStop)

        vm.selectPlaceAndCenter("p-colosseum")
        val ui = vm.uiState.value
        assertEquals(ExploreSheetStop.HALF, ui.sheetStop)
        assertEquals("p-colosseum", ui.selectedPlaceId)
        assertTrue(vm.camera.zoom >= 5.0)
    }

    @Test
    fun `HTTP 304 reuses the already validated map edition instance`() = runTest {
        val vm = ExploreViewModel("acct-unchanged")
        val store = PlaceLocalStore(ExploreVmTestStorage())
        val edition = validSnapshot("v1", basePlaces())
        store.save(edition)
        var cachedDuringFetch: io.tripventory.shared.explore.ExploreCatalogue? = null
        val sync = PlaceCatalogSync({ version ->
            assertEquals("v1", version)
            cachedDuringFetch = vm.uiState.value.catalogue
            PlaceSnapshotFetch.NotModified
        }, store)
        val cat = PlaceOfflineCatalogue(store, sync, dispatcher = Dispatchers.Unconfined)

        vm.loadCatalogue(cat, "en")

        assertSame(assertNotNull(cachedDuringFetch), vm.uiState.value.catalogue)
        assertTrue(vm.uiState.value.catalogueFresh)
    }

    @Test
    fun `returning to Explore refreshes a concurrently replaced edition`() = runTest {
        val store = PlaceLocalStore(ExploreVmTestStorage())
        store.save(validSnapshot("v1", basePlaces()))
        val requested = mutableListOf<String?>()
        val sync = PlaceCatalogSync({ version ->
            requested += version
            PlaceSnapshotFetch.NotModified
        }, store)
        val cat = PlaceOfflineCatalogue(store, sync, dispatcher = Dispatchers.Unconfined)
        val vm = ExploreViewModel("acct-return-replaced")

        vm.loadCatalogue(cat, "en")
        store.save(validSnapshot("v2", basePlaces()))
        vm.loadCatalogue(cat, "en")

        assertEquals(listOf<String?>("v1", "v2"), requested)
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
    }

    @Test
    fun `HTTP 304 never marks a different local edition fresh after concurrent replacement`() = runTest {
        val places = basePlaces()
        val store = PlaceLocalStore(ExploreVmTestStorage())
        store.save(validSnapshot("v1", places))
        val sync = PlaceCatalogSync({ version ->
            assertEquals("v1", version)
            store.save(validSnapshot("v2", places))
            PlaceSnapshotFetch.NotModified
        }, store)
        val cat = PlaceOfflineCatalogue(store, sync, dispatcher = Dispatchers.Unconfined)
        val vm = ExploreViewModel("acct-unchanged-replaced")

        vm.loadCatalogue(cat, "en")

        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertFalse(vm.uiState.value.catalogueFresh)
        assertNotNull(vm.uiState.value.catalogueError)
    }

    @Test
    fun `HTTP 304 Unchanged without a valid cached edition keeps catalogueFresh false and surfaces error`() = runTest {
        val storage = ExploreVmTestStorage()
        val store = PlaceLocalStore(storage)
        // Store a legacy snapshot (no ExploreEdition) directly so exploreCatalogue returns null on read.
        store.save(PlaceSnapshotDto(version = "v-legacy", places = basePlaces(), exploreEdition = null))
        val sync = PlaceCatalogSync({ PlaceSnapshotFetch.NotModified }, store)
        val cat = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-unchanged-bad")
        vm.loadCatalogue(cat, "en")
        val ui = vm.uiState.value
        assertNull(ui.catalogue)
        assertFalse(ui.catalogueFresh)
        assertNotNull(ui.catalogueError)
    }

    @Test
    fun `updateExploreSnapshot ignores empty uninitialized snapshot after serverRevision is loaded`() = runTest {
        val vm = ExploreViewModel("acct-remount-guard")
        val hydrated = ExploreStoreSnapshot(
            accountNamespace = "acct-remount-guard",
            state = ExploreState(footprintBeenIds = setOf("p-colosseum")),
            serverRevision = "rev-42",
            catalogueEdition = "v1",
            freshness = ExploreFreshness.FRESH,
        )
        vm.updateExploreSnapshot(hydrated)
        assertEquals("rev-42", vm.uiState.value.stateSnapshot.serverRevision)

        // Real OfflineExploreOverlay.project(serverState = null) produces isStale = true (!= ExploreState.EMPTY).
        val uninitializedProjection = OfflineExploreOverlay.project(serverState = null, outbox = emptyList())
        assertTrue(uninitializedProjection.state.isStale)
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-remount-guard",
                state = uninitializedProjection.state,
                serverRevision = null,
                freshness = ExploreFreshness.STALE_OFFLINE,
            )
        )
        assertEquals("rev-42", vm.uiState.value.stateSnapshot.serverRevision)
        assertEquals(setOf("p-colosseum"), vm.uiState.value.stateSnapshot.state.footprintBeenIds)

        // Genuine offline transition with known serverRevision must still apply.
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-remount-guard",
                state = ExploreState(footprintBeenIds = setOf("p-colosseum"), isStale = true),
                serverRevision = "rev-42",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.STALE_OFFLINE,
            )
        )
        assertEquals(ExploreFreshness.STALE_OFFLINE, vm.uiState.value.stateSnapshot.freshness)

        // A delayed other-account snapshot cannot hydrate this immutable account-scoped VM.
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-other",
                state = ExploreState(footprintBeenIds = setOf("other-private-place")),
                serverRevision = "other-revision",
                freshness = ExploreFreshness.FRESH,
            )
        )
        assertEquals("acct-remount-guard", vm.uiState.value.stateSnapshot.accountNamespace)
        assertEquals("rev-42", vm.uiState.value.stateSnapshot.serverRevision)
        assertEquals(setOf("p-colosseum"), vm.uiState.value.stateSnapshot.state.footprintBeenIds)
        // Account switching creates a new VM, never repurposes the old instance.
        val other = ExploreViewModel("acct-other")
        assertEquals("acct-other", other.uiState.value.stateSnapshot.accountNamespace)
        assertNull(other.uiState.value.stateSnapshot.serverRevision)
    }

    @Test
    fun `cancelling loadCatalogue mid-refresh while cached edition is shown rethrows cancellation and retries on return`() = runTest {
        val v1 = validSnapshot("v1", basePlaces())
        val v2 = validSnapshot("v2", basePlaces() + attraction("p-taj", "Taj Mahal", 27.1751, 78.0421, prominence = 10))
        val gate = kotlinx.coroutines.CompletableDeferred<PlaceSnapshotFetch>()
        var fetchCalls = 0
        val store = PlaceLocalStore(ExploreVmTestStorage())
        store.save(v1)
        val sync = PlaceCatalogSync({ _ ->
            fetchCalls++
            if (fetchCalls == 1) gate.await() else PlaceSnapshotFetch.Updated(v2)
        }, store)
        val cat = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-cancel-retry")
        val firstJob = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(cat, "en")
        }
        assertEquals("v1", vm.uiState.value.catalogue?.version)
        firstJob.cancel()
        firstJob.join()

        // Cancellation must not leave the screen marked offline or prevent retrying on return.
        assertFalse(vm.uiState.value.catalogueOffline)
        assertNull(vm.uiState.value.catalogueError)
        assertEquals("v1", vm.uiState.value.catalogue?.version)

        vm.loadCatalogue(cat, "en")
        assertEquals(2, fetchCalls)
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
        assertFalse(vm.uiState.value.catalogueOffline)
    }

    @Test
    fun `304 Unchanged reloads valid edition written concurrently during refresh`() = runTest {
        val store = PlaceLocalStore(ExploreVmTestStorage())
        store.save(PlaceSnapshotDto(version = "v-legacy", places = basePlaces(), exploreEdition = null))
        val sync = PlaceCatalogSync({ _ ->
            store.save(validSnapshot("v2", basePlaces()))
            PlaceSnapshotFetch.NotModified
        }, store)
        val cat = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-unchanged-concurrent")
        vm.loadCatalogue(cat, "en")
        val ui = vm.uiState.value
        assertEquals("v2", ui.catalogue?.version)
        assertFalse(ui.catalogueFresh)
        assertFalse(ui.catalogueOffline)
        assertNotNull(ui.catalogueError)

        vm.loadCatalogue(cat, "en")
        assertEquals("v2", vm.uiState.value.catalogue?.version)
        assertTrue(vm.uiState.value.catalogueFresh)
        assertNull(vm.uiState.value.catalogueError)
    }

    @Test
    fun `QuotaExceeded with empty cache keeps catalogueOffline false and surfaces error`() = runTest {
        val quotaStorage = object : OfflineCacheStorage {
            override fun getStringOrNull(key: String): String? = null
            override fun putString(key: String, value: String) {
                throw IllegalStateException("QuotaExceededError: storage limit reached")
            }
            override fun remove(key: String) = Unit
        }
        val store = PlaceLocalStore(quotaStorage)
        val sync = PlaceCatalogSync({ _ -> PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }, store)
        val cat = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-quota-empty")
        vm.loadCatalogue(cat, "en")
        val ui = vm.uiState.value
        assertNull(ui.catalogue)
        assertFalse(ui.catalogueOffline)
        assertFalse(ui.catalogueFresh)
        assertNotNull(ui.catalogueError)
    }

    @Test
    fun `late Unchanged and Updated responses do not undo manual map pan during search`() = runTest {
        val v1 = validSnapshot("v1", basePlaces())
        val store = PlaceLocalStore(ExploreVmTestStorage())
        store.save(v1)
        val deferred = kotlinx.coroutines.CompletableDeferred<PlaceSnapshotFetch>()
        val sync = PlaceCatalogSync({ _ -> deferred.await() }, store)
        val cat = PlaceOfflineCatalogue(store = store, sync = sync, dispatcher = Dispatchers.Unconfined)

        val vm = ExploreViewModel("acct-late-304")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.onViewportMeasured(800f)

        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(cat, "en")
        }
        vm.setQueryText("Mixed")

        // User manually pans to Ibiza (omitting St Kilda) while refresh is still in flight.
        val ibizaBounds = GeoBounds(south = 38.0, west = 0.5, north = 40.0, east = 2.5)
        vm.camera.fit(ibizaBounds)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        val settledCenter = vm.camera.center
        val settledZoom = vm.camera.zoom
        val settledIds = vm.uiState.value.displayedIds
        assertEquals(listOf("p-kotor-mixed"), settledIds)

        deferred.complete(PlaceSnapshotFetch.NotModified)
        job.join()

        assertEquals(settledCenter, vm.camera.center)
        assertEquals(settledZoom, vm.camera.zoom)
        assertEquals(settledIds, vm.uiState.value.displayedIds)

        // Repeat with a late Updated response during a second manual search pan.
        val updatedDeferred = kotlinx.coroutines.CompletableDeferred<PlaceSnapshotFetch>()
        val sync2 = PlaceCatalogSync({ _ -> updatedDeferred.await() }, store)
        val cat2 = PlaceOfflineCatalogue(store = store, sync = sync2, dispatcher = Dispatchers.Unconfined)
        val v2 = validSnapshot("v2", basePlaces())
        val job2 = launch(start = CoroutineStart.UNDISPATCHED) {
            vm.loadCatalogue(cat2, "en", forceRefresh = true)
        }
        updatedDeferred.complete(PlaceSnapshotFetch.Updated(v2))
        job2.join()

        assertEquals(settledCenter, vm.camera.center)
        assertEquals(settledZoom, vm.camera.zoom)
        assertEquals(settledIds, vm.uiState.value.displayedIds)
    }

    @Test
    fun `returning from full list mode restores a map-visible sheet stop and fits query entered while map was hidden`() = runTest {
        val sydney = attraction("p-sydney", "Sydney Opera House", -33.8568, 151.2153, prominence = 8)
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces() + sydney)) }
        val vm = ExploreViewModel("acct-show-map")
        vm.camera.updateViewport(IntSize(390, 208), 1f)
        vm.onViewportMeasured(390f)
        vm.loadCatalogue(cat, "en")

        // Zoom onto Rome first, expand phone sheet to FULL, switch to Full list, search Sydney, then tap Show map.
        vm.camera.moveTo(GeoPoint(41.8902, 12.4922), 7.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        vm.setSheetStop(ExploreSheetStop.FULL)
        vm.setMapHidden(true)
        vm.setQueryText("Sydney")
        assertTrue("p-sydney" in vm.uiState.value.displayedIds)

        vm.setMapHidden(false)
        val restored = vm.uiState.value
        assertFalse(restored.mapHidden)
        assertEquals(ExploreSheetStop.HALF, restored.sheetStop)
        assertTrue(abs(vm.camera.center.lat - (-33.8568)) < 2.0, "Expected camera fitted near Sydney, got ${vm.camera.center}")
        assertTrue("p-sydney" in restored.displayedIds)
        assertTrue(restored.nodes.any { it is MapNode.Place && it.id == "p-sydney" })
    }

    @Test
    fun `every map filter narrows the synchronized view model result and clear restores all places`() = runTest {
        val places = basePlaces().map { row ->
            val continents = when (row.geoEntityId) {
                "p-eiffel" -> listOf("EU")
                "p-colosseum" -> listOf("EU", "SA")
                "p-fjord" -> listOf("SA")
                else -> emptyList()
            }
            row.copy(
                categoryCode = if (row.geoEntityId == "p-fjord") "PEAK" else row.categoryCode,
                rarityTier = if (row.geoEntityId == "p-fjord") "MYTHIC" else row.rarityTier,
                explore = row.explore?.copy(
                    continentCodes = continents,
                    countryIso3s = if (row.geoEntityId in setOf("p-eiffel", "p-louvre")) listOf("FRA") else listOf("TST"),
                ),
            )
        }
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-filters")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")
        vm.setMapHidden(true)

        val state = ExploreState(
            footprintBeenIds = setOf("p-eiffel", "p-fjord"),
            wantEpisodesByPlace = mapOf(
                "p-louvre" to listOf(WantEpisode("w-louvre", "p-louvre", LocalDate(2026, 2, 1))),
                "p-fjord" to listOf(WantEpisode("w-fjord", "p-fjord", LocalDate(2026, 3, 1))),
            ),
        )
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-filters",
                state = state,
                serverRevision = "rev-filters",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.FRESH,
            )
        )

        fun ids() = vm.uiState.value.displayedIds.toSet()
        fun assertFiltered(expected: Set<String>) {
            assertEquals(expected, ids())
            vm.clearFilters()
            assertEquals(places.map { it.geoEntityId }.toSet(), ids())
        }

        vm.setStatus(ExploreStatusFilter.NOT_BEEN)
        assertFiltered(setOf("p-louvre", "p-colosseum", "p-kotor-mixed", "p-st-kilda", "p-unmapped"))
        vm.setStatus(ExploreStatusFilter.WANT)
        assertFiltered(setOf("p-louvre", "p-fjord"))
        vm.setStatus(ExploreStatusFilter.BEEN)
        assertFiltered(setOf("p-eiffel", "p-fjord"))
        vm.setStatus(ExploreStatusFilter.GO_AGAIN)
        assertFiltered(setOf("p-fjord"))
        vm.setUnescoKinds(setOf(UnescoKind.MIXED))
        assertFiltered(setOf("p-kotor-mixed", "p-st-kilda"))
        vm.toggleCategory("PEAK")
        assertFiltered(setOf("p-fjord"))
        vm.toggleRarity(RarityTier.MYTHIC)
        assertFiltered(setOf("p-fjord"))
        vm.toggleSet("WORLD_ICONS_250")
        assertFiltered(setOf("p-eiffel", "p-colosseum"))
        vm.toggleCountry("FRA")
        assertFiltered(setOf("p-eiffel", "p-louvre"))
        vm.toggleCountry("FRA")
        vm.toggleCountry("TST")
        vm.toggleCategory("PEAK")
        assertFiltered(setOf("p-fjord"))
        vm.toggleContinent("EU")
        assertFiltered(setOf("p-eiffel", "p-colosseum"))
        vm.toggleContinent("EU")
        vm.toggleContinent("SA")
        assertEquals(setOf("p-eiffel", "p-colosseum", "p-fjord"), ids())
        vm.clearFilters()
        vm.setQueryText("Mixed")
        assertFiltered(setOf("p-kotor-mixed", "p-st-kilda"))
    }

    @Test
    fun `empty filtered result offers clear filters and search everywhere through view model state`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-empty-recovery")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.onViewportMeasured(800f)
        vm.loadCatalogue(cat, "en")

        vm.setQueryText("No such place")
        assertTrue(vm.uiState.value.displayedIds.isEmpty())
        assertTrue(vm.uiState.value.hasActiveFilters)

        vm.searchEverywhere()
        val global = vm.uiState.value
        assertTrue(global.isGlobalListScope)
        assertTrue(global.displayedIds.isEmpty())

        vm.clearFilters()
        val recovered = vm.uiState.value
        assertFalse(recovered.hasActiveFilters)
        assertTrue(recovered.displayedIds.isNotEmpty())
    }

    @Test
    fun `score shortcuts reset score scope and order fresh matching places by exact overall score`() = runTest {
        val values = listOf(
            "seen-winner" to 990, "seen-runner-up" to 980,
            "z-unvisited-winner" to 902, "a-unvisited-runner-up" to 901,
            "unvisited-threshold" to 900, "unvisited-below-threshold" to 899,
        ) + (1..4).map { "unvisited-low-$it" to 800 - it }
        val scored = values.mapIndexed { index, (id, _) ->
            attraction(id, "Synthetic ${values.size - index}", 48.8, 2.3, prominence = values.size - index)
        }
        val editorial = values.mapIndexed { index, (id, value) ->
            val ordinal = index + 1
            val subject = "curated:$id"
            val score = SightScore(value, value, value, value, value, "Synthetic test data",
                "https://example.invalid/synthetic-score", SightScoreStatus.REVIEWED)
            EditorialSightDto(
                subjectId = subject,
                place = CandidatePreviewPlaceDto(subject, scored[index].name, listOf("TST"), "LANDMARK", 48.8, 2.3,
                    canonicalIdentity = subject),
                canonicalEntityId = id,
                publishedScore = PublishedSightScore(score, ordinal, ordinal, values.size, "2026-01-01"),
                canRecordVisit = true,
            )
        }
        // The real Explore loader rejects editions without an official UNESCO roster.
        val places = scored + attraction(
            "unrated", "Unrated fixture", 48.8, 2.3, prominence = 0,
            unescoRef = "600", unescoKind = UnescoKind.CULTURAL,
        )
        val (catalogue, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val owner = "score-shortcut-fixture"
        val vm = ExploreViewModel(owner)
        vm.loadCatalogue(catalogue, "en")
        assertTrue(vm.uiState.value.catalogueFresh, "Score fixture must load as a complete Explore edition")
        assertTrue(assertNotNull(vm.uiState.value.catalogue).places.none { it.publishedScore != null })
        vm.loadEditorialSights { editorial }
        assertEquals(10, assertNotNull(vm.uiState.value.catalogue).places.count { it.publishedScore != null })
        vm.setMapHidden(true)
        vm.updateExploreSnapshot(ExploreStoreSnapshot(
            accountNamespace = owner,
            state = ExploreState(footprintBeenIds = setOf("seen-winner", "seen-runner-up")),
            serverRevision = "fresh-score-fixture",
            catalogueEdition = "v1",
            freshness = ExploreFreshness.FRESH,
        ))

        vm.setTopScoreCount(10)
        vm.setSort(ExploreSort.SCORE_WOW)
        vm.setMinimumScore(980)
        assertEquals(10, vm.uiState.value.query.filter.topScoreCount)
        assertEquals(980, vm.uiState.value.query.filter.minimumScoreHundredths)

        vm.applyScoreShortcut(ExploreScoreShortcut.UNVISITED)
        val unvisited = vm.uiState.value
        assertEquals(ExploreSort.SCORE, unvisited.query.sort)
        assertEquals(ExploreStatusFilter.NOT_BEEN, unvisited.query.filter.status)
        assertEquals(900, unvisited.query.filter.minimumScoreHundredths)
        assertNull(unvisited.query.filter.minimumScoreDimension)
        assertNull(unvisited.query.filter.topScoreCount)
        assertEquals(
            listOf("z-unvisited-winner", "a-unvisited-runner-up", "unvisited-threshold"),
            unvisited.displayedIds,
        )

        vm.applyScoreShortcut(ExploreScoreShortcut.BEST_VISITED)
        val visited = vm.uiState.value
        assertEquals(ExploreStatusFilter.BEEN, visited.query.filter.status)
        assertNull(visited.query.filter.minimumScoreHundredths)
        assertEquals(listOf("seen-winner", "seen-runner-up"), visited.displayedIds)
    }

    @Test
    fun `every sort is stable through the view model and unknown date places stay last`() = runTest {
        val places = basePlaces()
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-sorts")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.onViewportMeasured(800f)
        vm.loadCatalogue(cat, "en")
        vm.setMapHidden(true)

        val state = ExploreState(
            footprintBeenIds = setOf("p-eiffel", "p-fjord"),
            evidencesByPlace = mapOf(
                "p-eiffel" to listOf(
                    PlaceEvidence("e-eiffel", "p-eiffel", EvidencePrecision.EXACT_DAY, LocalDate(2025, 12, 1), LocalDate(2025, 12, 1))
                ),
                "p-fjord" to listOf(
                    PlaceEvidence("e-fjord", "p-fjord", EvidencePrecision.EXACT_DAY, LocalDate(2026, 1, 1), LocalDate(2026, 1, 1))
                ),
            ),
            wantEpisodesByPlace = mapOf(
                "p-louvre" to listOf(WantEpisode("w-louvre", "p-louvre", LocalDate(2026, 2, 1))),
                "p-fjord" to listOf(WantEpisode("w-fjord", "p-fjord", LocalDate(2026, 3, 1))),
            ),
        )
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-sorts",
                state = state,
                serverRevision = "rev-sorts",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.FRESH,
            )
        )

        fun ids() = vm.uiState.value.displayedIds

        assertEquals(listOf("p-eiffel", "p-louvre", "p-colosseum", "p-fjord", "p-kotor-mixed", "p-st-kilda", "p-unmapped"), ids())

        vm.setSort(ExploreSort.NAME)
        assertEquals("p-colosseum", ids().first())
        assertEquals("p-st-kilda", ids().last())

        vm.setSort(ExploreSort.RARITY)
        assertEquals(listOf("p-eiffel", "p-louvre", "p-colosseum", "p-fjord", "p-kotor-mixed", "p-st-kilda", "p-unmapped"), ids())

        vm.camera.moveTo(GeoPoint(48.8584, 2.2945), 8.0)
        vm.setSort(ExploreSort.DISTANCE)
        assertEquals("p-eiffel", ids().first())
        assertEquals("p-unmapped", ids().last())

        vm.setSort(ExploreSort.DATE_INKED)
        assertEquals("p-fjord", ids().first())
        assertEquals("p-eiffel", ids()[1])
        assertEquals("p-unmapped", ids().last())

        vm.setSort(ExploreSort.DATE_WANTED)
        assertEquals("p-fjord", ids().first())
        assertEquals("p-louvre", ids()[1])
        assertEquals("p-unmapped", ids().last())
    }

    @Test
    fun `distance order follows map centre when panning and after switching sorts`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-moving-origin")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.setMapHidden(true)

        vm.camera.moveTo(GeoPoint(48.8584, 2.2945), 5.0)
        vm.setSort(ExploreSort.DISTANCE)
        assertEquals("p-eiffel", vm.uiState.value.displayedIds.first())

        vm.camera.moveTo(GeoPoint(41.8902, 12.4922), 5.0)
        vm.onMapSettled(GeoBounds.WORLD, 5)
        assertEquals("p-colosseum", vm.uiState.value.displayedIds.first())
        vm.setSort(ExploreSort.NAME)
        assertNull(vm.uiState.value.query.origin)
        vm.setSort(ExploreSort.DISTANCE)
        assertEquals("p-colosseum", vm.uiState.value.displayedIds.first())
    }

    @Test
    fun `clear restores camera before both facets and text even if cleared in list mode`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-clear-camera")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.camera.moveTo(GeoPoint(-34.0, 150.0), 5.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        val original = vm.camera.center to vm.camera.zoom

        vm.toggleSet("WORLD_ICONS_250")
        assertNotEquals(original.first, vm.camera.center)
        val beforeSearch = vm.camera.center to vm.camera.zoom
        vm.setQueryText("Colosseum")
        assertNotEquals(beforeSearch, vm.camera.center to vm.camera.zoom)
        vm.setQueryText("")
        assertEquals(setOf("WORLD_ICONS_250"), vm.uiState.value.query.filter.setCodes)
        assertEquals(beforeSearch, vm.camera.center to vm.camera.zoom)

        vm.searchEverywhere()
        vm.clearFilters()
        assertTrue(vm.uiState.value.isGlobalListScope)
        assertEquals(original, vm.camera.center to vm.camera.zoom)
        vm.setMapHidden(false)
        assertEquals(original, vm.camera.center to vm.camera.zoom)
    }

    @Test
    fun `hunt lens shows only held ids and back restores the previous filter and camera`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-hunt-lens")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.setQueryText("Fjord")
        vm.toggleUnescoBarVisible()
        vm.camera.moveTo(GeoPoint(62.1008, 7.0940), 7.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        val previousFilter = vm.uiState.value.query.filter
        val previousCamera = vm.camera.center to vm.camera.zoom

        vm.openHuntLens(setOf("p-eiffel", "p-colosseum"))
        val lens = vm.uiState.value
        assertEquals(setOf("p-eiffel", "p-colosseum"), lens.query.filter.ids)
        assertEquals(setOf("p-eiffel", "p-colosseum"), lens.displayedIds.toSet())
        assertEquals(2, lens.viewportResult.counts.total)
        val nodeIds = lens.nodes.flatMap { node ->
            when (node) {
                is MapNode.Place -> listOf(node.id)
                is MapNode.Cluster -> node.memberIds
            }
        }
        assertEquals(setOf("p-eiffel", "p-colosseum"), nodeIds.toSet())
        assertNotEquals(previousCamera, vm.camera.center to vm.camera.zoom)

        assertEquals("Fjord", vm.closeHuntLens())
        val restored = vm.uiState.value
        assertEquals(previousFilter, restored.query.filter)
        assertEquals(previousCamera, vm.camera.center to vm.camera.zoom)
        assertTrue(restored.unescoBarVisible)
        assertFalse(restored.query.filter.ids.isNotEmpty())
    }

    @Test
    fun `undo clear inside a hunt reinstates its back destination`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-hunt-undo-return")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.setQueryText("Fjord")
        val previous = vm.uiState.value.query.filter
        val previousCamera = vm.camera.center to vm.camera.zoom
        vm.openHuntLens(setOf("p-eiffel"))
        vm.clearFilters()
        assertFalse(vm.uiState.value.huntLensActive)
        assertTrue(vm.uiState.value.canUndoFilterClear)
        vm.undoFilterClear()
        assertEquals(setOf("p-eiffel"), vm.uiState.value.query.filter.ids)
        assertEquals("Fjord", vm.closeHuntLens())
        assertEquals(previous, vm.uiState.value.query.filter)
        assertEquals(previousCamera, vm.camera.center to vm.camera.zoom)
        assertFalse(vm.uiState.value.canUndoFilterClear)
    }

    @Test
    fun `new hunt after clearing does not reuse an old return state`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-hunt-new-return")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        vm.setQueryText("Fjord")
        vm.openHuntLens(setOf("p-eiffel"))
        vm.clearFilters()
        vm.setQueryText("Colosseum")
        val previous = vm.uiState.value.query.filter
        vm.setSheetStop(ExploreSheetStop.PEEK)
        vm.openHuntLens(setOf("p-eiffel"))
        assertEquals("Colosseum", vm.closeHuntLens())
        assertEquals(previous, vm.uiState.value.query.filter)
        assertEquals(ExploreSheetStop.PEEK, vm.uiState.value.sheetStop)
        assertFalse(vm.uiState.value.canUndoFilterClear)
    }

    @Test
    fun `hunt lens list keeps unmapped held ids without inventing map pins`() = runTest {
        // basePlaces already includes p-unmapped; a duplicate ID rejects the entire snapshot.
        val places = basePlaces()
        assertEquals(places.size, places.map { it.geoEntityId }.distinct().size)
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v-unmapped", places)) }
        val vm = ExploreViewModel("acct-hunt-unmapped")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")

        assertNotNull(vm.uiState.value.catalogue)
        vm.openHuntLens(setOf("p-eiffel", "p-unmapped"))
        val lens = vm.uiState.value
        assertEquals(setOf("p-eiffel"), lens.displayedIds.toSet())
        assertEquals(listOf("p-unmapped"), lens.activeUnmappedIds)
        assertEquals(2, huntLensCounts(lens.viewportResult).total)
        val nodeIds = lens.nodes.flatMap { node ->
            when (node) {
                is MapNode.Place -> listOf(node.id)
                is MapNode.Cluster -> node.memberIds
            }
        }
        assertEquals(setOf("p-eiffel"), nodeIds.toSet())

        // Panning must not silently remove members from the exact hunt list.
        vm.camera.moveTo(GeoPoint(-33.9, 151.2), 8.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        val panned = vm.uiState.value
        assertEquals(setOf("p-eiffel"), panned.displayedIds.toSet())
        assertEquals(listOf("p-unmapped"), panned.activeUnmappedIds)
        assertEquals(2, huntLensCounts(panned.viewportResult).total)
        assertTrue(panned.nodes.isEmpty())
    }

    @Test
    fun `canonical set scope survives map and list switches without personal collection state`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-scope")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.onViewportMeasured(800f)
        vm.loadCatalogue(cat, "en")
        vm.updateExploreSnapshot(
            ExploreStoreSnapshot(
                accountNamespace = "acct-scope",
                state = ExploreState(footprintBeenIds = setOf("p-eiffel")),
                serverRevision = "rev-scope",
                catalogueEdition = "v1",
                freshness = ExploreFreshness.FRESH,
            )
        )

        vm.setQueryText("Fjord")
        val unrelated = vm.uiState.value
        assertFalse(vm.applySystemSetScope("71173449-b692-476c-a2e4-af41e8b34192"))
        assertFalse(vm.applySystemSetScope("UNKNOWN_WORLD_SET"))
        assertSame(unrelated, vm.uiState.value)
        assertTrue(vm.applySystemSetScope("world_icons_250", SetMemberFilter.MISSING))
        val scoped = vm.uiState.value
        assertEquals("WORLD_ICONS_250", scoped.systemSetScope)
        assertEquals(SetMemberFilter.MISSING, scoped.systemSetMemberFilter)
        assertEquals(setOf("WORLD_ICONS_250"), scoped.query.filter.setCodes)
        assertEquals(ExploreStatusFilter.NOT_BEEN, scoped.query.filter.status)
        assertNull(scoped.query.filter.queryText)
        assertEquals(setOf("p-colosseum"), scoped.displayedIds.toSet())

        vm.setMapHidden(true)
        vm.setMapHidden(false)
        val restored = vm.uiState.value
        assertEquals("WORLD_ICONS_250", restored.systemSetScope)
        assertEquals(SetMemberFilter.MISSING, restored.systemSetMemberFilter)
        assertEquals(setOf("WORLD_ICONS_250"), restored.query.filter.setCodes)
        assertEquals(setOf("p-colosseum"), restored.displayedIds.toSet())

        vm.clearFilters()
        val cleared = vm.uiState.value
        assertNull(cleared.systemSetScope)
        assertEquals(SetMemberFilter.ALL, cleared.systemSetMemberFilter)
        assertEquals(emptySet(), cleared.query.filter.setCodes)
        assertEquals(ExploreStatusFilter.ALL, cleared.query.filter.status)
    }

    @Test
    fun `city layer uses only curated OD-11 cities and never changes attraction counts`() = runTest {
        val capital = PlaceSnapshotEntryDto(
            geoEntityId = "c-paris",
            entityType = "CITY",
            name = "Paris",
            countryName = "France",
            countryIso3 = "FRA",
            latitude = 48.8566,
            longitude = 2.3522,
            worldSetCodes = listOf("NATIONAL_CAPITALS"),
            searchRank = 100,
        )
        val ordinaryCity = capital.copy(
            geoEntityId = "c-versailles",
            name = "Versailles",
            latitude = 48.8014,
            longitude = 2.1301,
            worldSetCodes = emptyList(),
            searchRank = 50,
        )
        val (cat, _) = testCatalogue {
            PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces() + capital + ordinaryCity))
        }
        val vm = ExploreViewModel("acct-city-layer")
        vm.camera.updateViewport(IntSize(800, 560), 1f)
        vm.loadCatalogue(cat, "en")
        val before = vm.uiState.value

        vm.loadCityLayer(cat)
        assertTrue(vm.uiState.value.cityLayerPoints.isEmpty())
        vm.setCityLayerVisible(true)
        vm.loadCityLayer(cat)
        val after = vm.uiState.value
        assertEquals(listOf(ExploreCityPoint("c-paris", "Paris", GeoPoint(48.8566, 2.3522))), after.cityLayerPoints)
        assertTrue(after.cityLayerVisible)
        assertEquals(before.viewportResult.counts, after.viewportResult.counts)
        assertEquals(before.displayedIds, after.displayedIds)
        assertEquals(before.nodes, after.nodes)
    }

    @Test
    fun `missing scope waits for known history and then uses real membership`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-unknown")
        assertTrue(vm.supportsSystemSetScope("WORLD_NATIONAL_PARKS"))
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        assertTrue(vm.applySystemSetScope("WORLD_ICONS_250", SetMemberFilter.MISSING))
        vm.searchEverywhere()
        assertTrue(vm.uiState.value.statusFilterPending)
        assertTrue(vm.uiState.value.displayedIds.isEmpty())
        assertTrue(vm.uiState.value.nodes.isEmpty())
        vm.updateExploreSnapshot(ExploreStoreSnapshot(
            accountNamespace = "acct-unknown",
            serverRevision = "rev",
            catalogueEdition = "v1",
            state = ExploreState(footprintBeenIds = setOf("p-eiffel")),
            freshness = ExploreFreshness.FRESH,
        ))
        assertFalse(vm.uiState.value.statusFilterPending)
        assertEquals(listOf("p-colosseum"), vm.uiState.value.displayedIds)
    }

    @Test
    fun `new atlas edition waits for matching private history before computing missing places`() = runTest {
        val places = basePlaces()
        val (cat, setFetch) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", places)) }
        val vm = ExploreViewModel("acct-edition-transition")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        val versionOne = ExploreStoreSnapshot(
            accountNamespace = vm.accountNamespace,
            serverRevision = "rev-1",
            catalogueEdition = "v1",
            state = ExploreState(footprintBeenIds = setOf("p-eiffel")),
            freshness = ExploreFreshness.FRESH,
        )
        vm.updateExploreSnapshot(versionOne)
        vm.setStatus(ExploreStatusFilter.NOT_BEEN)
        vm.searchEverywhere()
        assertTrue("p-colosseum" in vm.uiState.value.displayedIds)

        // The public catalogue refresh finishes first, while private history is still in flight.
        setFetch { PlaceSnapshotFetch.Updated(validSnapshot("v2", places)) }
        vm.loadCatalogue(cat, "en", forceRefresh = true)
        val loadingHistory = vm.uiState.value
        assertEquals("v2", loadingHistory.catalogue?.version)
        assertEquals("v1", loadingHistory.stateSnapshot.catalogueEdition)
        assertTrue(loadingHistory.statusFilterPending)
        assertTrue(loadingHistory.displayedIds.isEmpty())
        assertTrue(loadingHistory.nodes.isEmpty())

        // An older request may still complete without the store's mismatch flag set.
        vm.updateExploreSnapshot(versionOne.copy(serverRevision = "late-v1"))
        assertTrue(vm.uiState.value.statusFilterPending)
        vm.updateExploreSnapshot(versionOne.copy(
            catalogueEdition = "v2",
            serverRevision = "rev-2",
            state = ExploreState(footprintBeenIds = setOf("p-colosseum")),
        ))
        assertFalse(vm.uiState.value.statusFilterPending)
        assertTrue("p-eiffel" in vm.uiState.value.displayedIds)
        assertFalse("p-colosseum" in vm.uiState.value.displayedIds)
    }

    @Test
    fun `reset with no eligible map anchors restores overview without clearing filters`() = runTest {
        val (cat, _) = testCatalogue { PlaceSnapshotFetch.Updated(validSnapshot("v1", basePlaces())) }
        val vm = ExploreViewModel("acct-reset-camera")
        vm.camera.updateViewport(IntSize(900, 560), 1f)
        vm.onViewportMeasured(900f)
        vm.loadCatalogue(cat, "en")
        val overview = vm.camera.center to vm.camera.zoom

        vm.camera.moveTo(GeoPoint(48.8566, 2.3522), 8.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        vm.setQueryText("No matching place")
        assertTrue(vm.uiState.value.displayedIds.isEmpty())
        vm.resetCamera()
        assertEquals(overview, vm.camera.center to vm.camera.zoom)
        assertEquals("No matching place", vm.uiState.value.query.filter.queryText)

        vm.clearFilters()
        vm.camera.moveTo(GeoPoint(48.8566, 2.3522), 8.0)
        vm.onMapSettled(vm.camera.visibleBounds, vm.camera.integerZoom)
        vm.setStatus(ExploreStatusFilter.NOT_BEEN)
        assertTrue(vm.uiState.value.statusFilterPending)
        vm.resetCamera()
        assertEquals(overview, vm.camera.center to vm.camera.zoom)
        assertEquals(ExploreStatusFilter.NOT_BEEN, vm.uiState.value.query.filter.status)
    }

}
