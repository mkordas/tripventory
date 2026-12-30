@file:OptIn(io.kotest.common.ExperimentalKotest::class)

package io.tripventory.shared.explore

import io.kotest.core.spec.style.FunSpec
import io.kotest.property.PropTestConfig
import io.kotest.property.checkAll
import io.tripventory.shared.domain.RarityTier
import kotlinx.datetime.LocalDate
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ExploreIndexPropertyTest : FunSpec({

    test("invariant: nodes cover every mappable query ID exactly once with exact counts across random zooms and viewports") {
        val catalogue = syntheticCatalogue(seed = 80501, count = 240, unmappedCount = 20, serialCount = 30)
        val index = ExploreIndex(catalogue)
        val state = syntheticState(catalogue, seed = 80502)

        checkAll<Long>(150, PropTestConfig(seed = 80503)) { rawSeed ->
            val rng = Random(rawSeed)
            val useGlobal = rng.nextInt(4) == 0
            val bounds = if (useGlobal) null else randomBounds(rng)
            val status = ExploreStatusFilter.entries[rng.nextInt(ExploreStatusFilter.entries.size)]
            val sort = ExploreSort.entries[rng.nextInt(ExploreSort.entries.size)]
            val zoom = rng.nextInt(1, 19)
            val q = ExploreQuery(
                bounds = bounds,
                filter = ExploreFilter(status = status),
                sort = sort,
                origin = GeoPoint(rng.nextDouble(-60.0, 60.0), rng.nextDouble(-180.0, 180.0)),
            )

            val result = index.query(q, state)
            val nodes = index.nodes(q, state, zoom)

            // Every mappable ID of query appears in nodes exactly once.
            val coveredIds = ArrayList<String>(result.mappedIds.size)
            var nodeTotal = 0
            var nodeBeen = 0
            var nodeWant = 0

            for (node in nodes) {
                when (node) {
                    is MapNode.Place -> {
                        coveredIds.add(node.id)
                        nodeTotal += 1
                        val ink = state.inkStateOf(node.id)
                        if (ink == InkState.INKED || ink == InkState.GO_AGAIN) nodeBeen += 1
                        if (ink == InkState.WANT || ink == InkState.GO_AGAIN) nodeWant += 1
                        assertNotNull(node.anchor, "Place node must have a valid anchor")
                        if (bounds != null) {
                            assertTrue(bounds.contains(node.anchor!!), "Place anchor must be inside viewport")
                        }
                    }
                    is MapNode.Cluster -> {
                        assertTrue(node.total >= 2, "Cluster must contain at least 2 places")
                        assertEquals(node.total, node.memberIds.size)
                        coveredIds.addAll(node.memberIds)
                        nodeTotal += node.total
                        nodeBeen += node.been
                        nodeWant += node.want

                        // Verify topPlaceId is lowest prominence, tie-broken by id.
                        val expectedTop = node.memberIds
                            .map { index.findById(it)!! }
                            .minWith(compareBy<ExplorePlace> { it.prominence }.thenBy { it.id })
                        assertEquals(expectedTop.id, node.topPlaceId)
                        assertTrue(node.key.startsWith("$zoom/"), "Cluster key must start with z/: ${node.key}")
                    }
                }
            }

            assertEquals(result.mappedIds.size, coveredIds.size, "Duplicate or missing mapped ID in nodes")
            assertEquals(result.mappedIds.toSet(), coveredIds.toSet(), "Covered IDs must match query.mappedIds")

            // Exact counts match between query and sum of map nodes.
            assertEquals(result.mappedCounts.total, nodeTotal)
            assertEquals(result.mappedCounts.been, nodeBeen)
            assertEquals(result.mappedCounts.want, nodeWant)

            if (bounds == null) {
                // Global scope: total = mapped + unmapped.
                assertEquals(result.mappedCounts.total + result.unmappedCounts.total, result.counts.total)
                assertEquals(result.mappedCounts.been + result.unmappedCounts.been, result.counts.been)
                assertEquals(result.mappedCounts.want + result.unmappedCounts.want, result.counts.want)
                assertEquals(result.ids.size, result.counts.total)
                // Each subset keeps its relative order in the full list for every sort.
                val expectedMapped = result.ids.filter { index.anchorFor(it) != null }
                val expectedUnmapped = result.ids.filter { index.anchorFor(it) == null }
                assertEquals(expectedMapped, result.mappedIds, "Mapped order differs for $sort")
                assertEquals(expectedUnmapped, result.unmappedIds, "Unmapped order differs for $sort")
            } else {
                // Viewport scope: counts cover mapped IDs only; unmapped stay separate.
                assertEquals(result.mappedCounts, result.counts)
                assertEquals(result.mappedIds, result.ids)
            }
        }
    }

    test("a map drawn larger than its integer zoom shows more discovery pins and still covers every place once") {
        val catalogue = syntheticCatalogue(seed = 80511, count = 600, unmappedCount = 0, serialCount = 0)
        val index = ExploreIndex(catalogue)
        val state = syntheticState(catalogue, seed = 80512)
        val query = ExploreQuery(bounds = null)
        val base = index.discoveryNodes(query, state, 1)
        val drawnLarger = index.discoveryNodes(query, state, 1, scale = 1.8)
        assertTrue(drawnLarger.size > base.size, "Expected more pins, got ${drawnLarger.size} after ${base.size}")
        assertEquals(base, index.discoveryNodes(query, state, 1, scale = 0.5), "A smaller drawing never merges more")
        val covered = drawnLarger.flatMap { if (it is MapNode.Cluster) it.memberIds else listOf((it as MapNode.Place).id) }
        assertEquals(index.query(query, state).mappedIds.sorted(), covered.sorted())
    }

    test("global prominence shares the existing ID list when only one subset matches") {
        val mapped = place(id = "mapped", name = "Mapped", lat = 0.0, lon = 0.0, prominence = 2)
        val unmapped = place(id = "unmapped", name = "Unmapped", lat = null, lon = null, prominence = 1)
        val state = ExploreState(footprintBeenIds = emptySet())
        val query = ExploreQuery(bounds = null, sort = ExploreSort.PROMINENCE)

        val mappedOnly = ExploreIndex(listOf(mapped)).query(query, state)
        assertTrue(mappedOnly.ids === mappedOnly.mappedIds)
        assertEquals(listOf("mapped"), mappedOnly.ids)

        val unmappedOnly = ExploreIndex(listOf(unmapped)).query(query, state)
        assertTrue(unmappedOnly.ids === unmappedOnly.unmappedIds)
        assertEquals(listOf("unmapped"), unmappedOnly.ids)

        val mixed = ExploreIndex(listOf(mapped, unmapped)).query(query, state)
        assertEquals(listOf("unmapped", "mapped"), mixed.ids)
        assertEquals(listOf("mapped"), mixed.mappedIds)
        assertEquals(listOf("unmapped"), mixed.unmappedIds)
    }

    test("global prominence reuses filtered subsets of a mixed catalogue, including empty results") {
        val index = ExploreIndex(
            listOf(
                place(id = "z", name = "Mapped Z", lat = 0.0, lon = 0.0, prominence = 1),
                place(id = "b", name = "Unlocated B", lat = null, lon = null, prominence = 1),
                place(id = "a", name = "Mapped A", lat = 1.0, lon = 1.0, prominence = 1),
                place(id = "c", name = "Unlocated C", lat = null, lon = null, prominence = 1),
            ),
        )
        val state = ExploreState(footprintBeenIds = setOf("a", "c"))
        val query = ExploreQuery(bounds = null, sort = ExploreSort.PROMINENCE)

        val mapped = index.query(query.copy(filter = ExploreFilter(queryText = "mapped")), state)
        assertTrue(mapped.ids === mapped.mappedIds)
        assertEquals(listOf("a", "z"), mapped.ids)
        assertTrue(mapped.unmappedIds.isEmpty())
        assertEquals(Counts(total = 2, been = 1, want = 0), mapped.counts)
        assertEquals(mapped.mappedCounts, mapped.counts)

        val unmapped = index.query(query.copy(filter = ExploreFilter(onlyUnmapped = true)), state)
        assertTrue(unmapped.ids === unmapped.unmappedIds)
        assertEquals(listOf("b", "c"), unmapped.ids)
        assertTrue(unmapped.mappedIds.isEmpty())
        assertEquals(Counts(total = 2, been = 1, want = 0), unmapped.counts)
        assertEquals(unmapped.unmappedCounts, unmapped.counts)

        val empty = index.query(query.copy(filter = ExploreFilter(queryText = "no-match")), state)
        assertTrue(empty.ids === empty.mappedIds || empty.ids === empty.unmappedIds)
        assertTrue(empty.ids.isEmpty())
        assertTrue(empty.mappedIds.isEmpty())
        assertTrue(empty.unmappedIds.isEmpty())
        assertEquals(Counts(total = 0, been = 0, want = 0), empty.counts)

        val mixed = index.query(query, state)
        assertEquals(listOf("a", "b", "c", "z"), mixed.ids)
        assertEquals(listOf("a", "z"), mixed.mappedIds)
        assertEquals(listOf("b", "c"), mixed.unmappedIds)
        assertEquals(Counts(total = 4, been = 2, want = 0), mixed.counts)
    }

    test("unmapped places are never pinned at (0, 0) and are included in global totals only") {
        val unmapped = place(id = "unmapped-1", name = "Atlantis", lat = null, lon = null, prominence = 1)
        val mapped = place(id = "mapped-1", name = "Null Island Buoy", lat = 0.0, lon = 0.0, prominence = 2)
        val index = ExploreIndex(listOf(unmapped, mapped))
        val state = ExploreState(footprintBeenIds = setOf("unmapped-1"))

        val global = index.query(ExploreQuery(bounds = null), state)
        assertEquals(2, global.counts.total)
        assertEquals(1, global.counts.been)
        assertEquals(listOf("mapped-1"), global.mappedIds)
        assertEquals(listOf("unmapped-1"), global.unmappedIds)

        val nullIslandViewport = GeoBounds(south = -1.0, west = -1.0, north = 1.0, east = 1.0)
        val viewport = index.query(ExploreQuery(bounds = nullIslandViewport), state)
        assertEquals(1, viewport.counts.total)
        assertEquals(0, viewport.counts.been)
        assertEquals(listOf("mapped-1"), viewport.ids)
        assertEquals(listOf("unmapped-1"), viewport.unmappedIds)

        val nodes = index.nodes(ExploreQuery(bounds = nullIslandViewport), state, zoom = 10)
        assertEquals(1, nodes.size)
        assertEquals("mapped-1", (nodes.single() as MapNode.Place).id)
    }

    test("global prominence order interleaves mapped and unmapped ties and retains filtered counts") {
        val places = listOf(
            place(id = "z", name = "Z", lat = 0.0, lon = 0.0, prominence = 1),
            place(id = "b", name = "B", lat = null, lon = null, prominence = 1),
            place(id = "a", name = "A", lat = 0.0, lon = 0.0, prominence = 1),
            place(id = "c", name = "C", lat = null, lon = null, prominence = 2),
        )
        val index = ExploreIndex(places)
        val state = ExploreState(footprintBeenIds = setOf("b", "z"))
        val all = index.query(ExploreQuery(), state)
        assertEquals(listOf("a", "b", "z", "c"), all.ids)
        assertEquals(listOf("a", "z"), all.mappedIds)
        assertEquals(listOf("b", "c"), all.unmappedIds)
        assertEquals(Counts(total = 4, been = 2, want = 0), all.counts)

        val been = index.query(ExploreQuery(filter = ExploreFilter(status = ExploreStatusFilter.BEEN)), state)
        assertEquals(listOf("b", "z"), been.ids)
        assertEquals(Counts(total = 2, been = 2, want = 0), been.counts)

        val unmapped = index.query(ExploreQuery(filter = ExploreFilter(onlyUnmapped = true)), state)
        assertEquals(listOf("b", "c"), unmapped.ids)
        assertTrue(unmapped.mappedIds.isEmpty())
        assertEquals(Counts(total = 2, been = 1, want = 0), unmapped.counts)
    }

    test("merged collapsed cells retain sorted members when prominence orders interleave") {
        val zoom = 10
        val worldDp = 256.0 * (1L shl zoom)
        val boundaryLon = (64.0 / worldDp) * 360.0 - 180.0
        val deltaLon = (0.3 / worldDp) * 360.0
        val places = listOf(
            place(id = "left-late", name = "Left late", lat = 0.0, lon = boundaryLon - deltaLon, prominence = 4),
            place(id = "right-first", name = "Right first", lat = 0.0, lon = boundaryLon + deltaLon, prominence = 2),
            place(id = "left-first", name = "Left first", lat = 0.0, lon = boundaryLon - deltaLon, prominence = 1),
            place(id = "right-late", name = "Right late", lat = 0.0, lon = boundaryLon + deltaLon, prominence = 3),
        )
        val nodes = ExploreIndex(places).nodes(ExploreQuery(), ExploreState.EMPTY, zoom)
        val cluster = nodes.single() as MapNode.Cluster
        assertEquals(listOf("left-first", "right-first", "right-late", "left-late"), cluster.memberIds)
        assertEquals("left-first", cluster.topPlaceId)
        assertEquals(4, cluster.total)
    }

    test("component-only viewport matches serial property once with deterministic visible anchor and non-counting detail markers") {
        val serial = ExplorePlace(
            id = "unesco-serial-1",
            name = "Struve Geodetic Arc",
            lat = 59.0,
            lon = 26.0, // Estonia (outside viewport)
            categoryCode = "MONUMENT",
            unescoKind = UnescoKind.CULTURAL,
            rarity = RarityTier.RARE,
            prominence = 1001,
            countryIso3 = listOf("EST", "NOR", "SWE"),
            setCodes = listOf("UNESCO"),
            artKey = "unesco-1187",
            componentCount = 3,
            componentPoints = listOf(
                GeoPoint(70.66, 23.68), // Hammerfest (inside viewport)
                GeoPoint(69.0, 23.0),   // Inside viewport (second visible component)
                GeoPoint(45.3, 28.9),   // Outside viewport
            ),
            autoVisit = AutoVisitMode.SUGGEST,
        )
        val index = ExploreIndex(listOf(serial))
        val state = ExploreState(footprintBeenIds = setOf(serial.id))
        val arcticViewport = GeoBounds(south = 68.0, west = 20.0, north = 72.0, east = 25.0)
        val q = ExploreQuery(bounds = arcticViewport)

        val result = index.query(q, state)
        assertEquals(listOf("unesco-serial-1"), result.ids)
        assertEquals(Counts(total = 1, been = 1, want = 0), result.counts)

        val nodes = index.nodes(q, state, zoom = 8)
        assertEquals(1, nodes.size)
        val placeNode = nodes.single() as MapNode.Place
        assertEquals("unesco-serial-1", placeNode.id)
        assertEquals(GeoPoint(70.66, 23.68), placeNode.anchor)

        // Second visible component is exposed strictly as a non-counting detail marker.
        val markers = index.componentMarkers(q, state)
        assertEquals(1, markers.size)
        assertEquals("unesco-serial-1", markers[0].placeId)
        assertEquals(1, markers[0].componentIndex)
        assertEquals(GeoPoint(69.0, 23.0), markers[0].point)
    }

    test("antimeridian bounds, clustering centroid, and geodesic within/along work across +-180") {
        val fijiWest = place(id = "fiji-w", name = "Taveuni West", lat = -16.8, lon = 179.95, prominence = 10)
        val fijiEast = place(id = "fiji-e", name = "Taveuni East", lat = -16.8, lon = -179.95, prominence = 20)
        val london = place(id = "london", name = "Tower of London", lat = 51.5, lon = -0.07, prominence = 5)
        val index = ExploreIndex(listOf(fijiWest, fijiEast, london))

        val pacificBounds = GeoBounds(south = -20.0, west = 178.0, north = -14.0, east = -178.0)
        assertTrue(pacificBounds.crossesAntimeridian)
        assertTrue(pacificBounds.contains(-16.8, 179.95))
        assertTrue(pacificBounds.contains(-16.8, -179.95))
        assertFalse(pacificBounds.contains(51.5, -0.07))

        val result = index.query(ExploreQuery(bounds = pacificBounds), ExploreState.EMPTY)
        assertEquals(listOf("fiji-w", "fiji-e"), result.ids)

        // Cluster across the antimeridian has a centroid near +-180, NOT near 0.
        val nodes = index.nodes(ExploreQuery(bounds = pacificBounds), ExploreState.EMPTY, zoom = 6)
        assertEquals(1, nodes.size)
        val cluster = nodes.single() as MapNode.Cluster
        assertEquals(2, cluster.total)
        assertTrue(abs(cluster.lon) > 179.0, "Antimeridian cluster lon should be near +-180, was ${cluster.lon}")
        assertTrue(cluster.bounds.crossesAntimeridian, "Cluster bounds should cross antimeridian")

        // Geodesic within across the antimeridian (~10.6 km between 179.95 and -179.95 at lat -16.8).
        val hits = index.within(GeoPoint(-16.8, 179.98), radiusM = 20_000.0)
        assertEquals(listOf("fiji-w", "fiji-e"), hits.map { it.placeId })

        // Geodesic along across the antimeridian.
        val corridorHits = index.along(
            listOf(GeoPoint(-16.8, 179.5), GeoPoint(-16.8, -179.5)),
            halfWidthM = 5_000.0,
        )
        assertEquals(setOf("fiji-w", "fiji-e"), corridorHits.map { it.placeId }.toSet())
    }

    test("max-zoom overlaps and adjacent grid collisions expose a cluster/spider list instead of hiding places") {
        // Identical coordinates at max zoom (18) must produce an overlap cluster with both members.
        val p1 = place(id = "same-1", name = "Shrine A", lat = 35.6762, lon = 139.6503, prominence = 10)
        val p2 = place(id = "same-2", name = "Shrine B", lat = 35.6762, lon = 139.6503, prominence = 20)
        val sameIndex = ExploreIndex(listOf(p1, p2))
        val maxZoomNodes = sameIndex.nodes(ExploreQuery(), ExploreState.EMPTY, zoom = 18)
        assertEquals(1, maxZoomNodes.size)
        val overlap = maxZoomNodes.single() as MapNode.Cluster
        assertTrue(overlap.isOverlap)
        assertEquals(listOf("same-1", "same-2"), overlap.memberIds)
        assertEquals("same-1", overlap.topPlaceId)

        // Two places straddling a 64 dp cell boundary at zoom 10 (only ~0.5 dp apart) must merge rather than collide.
        val zoom = 10
        val worldDp = 256.0 * (1L shl zoom)
        val boundaryLon = (64.0 / worldDp) * 360.0 - 180.0
        val deltaLon = (0.3 / worldDp) * 360.0
        val left = place(id = "adj-left", name = "Left", lat = 0.0, lon = boundaryLon - deltaLon, prominence = 5)
        val right = place(id = "adj-right", name = "Right", lat = 0.0, lon = boundaryLon + deltaLon, prominence = 8)
        val adjIndex = ExploreIndex(listOf(left, right))
        val adjNodes = adjIndex.nodes(ExploreQuery(), ExploreState.EMPTY, zoom = zoom)
        assertEquals(1, adjNodes.size)
        val adjCluster = adjNodes.single() as MapNode.Cluster
        assertEquals(setOf("adj-left", "adj-right"), adjCluster.memberIds.toSet())

        // Two places in the same cell at zoom 16 that are >= 28 dp apart expand into individual Place nodes.
        val z16WorldDp = 256.0 * (1L shl 16)
        val sepLon = (36.0 / z16WorldDp) * 360.0 // 36 dp apart inside one 64 dp cell
        val baseLon = (10.0 / z16WorldDp) * 360.0 - 180.0
        val farA = place(id = "sep-a", name = "Sep A", lat = 0.0, lon = baseLon, prominence = 1)
        val farB = place(id = "sep-b", name = "Sep B", lat = 0.0, lon = baseLon + sepLon, prominence = 2)
        val sepIndex = ExploreIndex(listOf(farA, farB))
        val sepNodes = sepIndex.nodes(ExploreQuery(), ExploreState.EMPTY, zoom = 16)
        assertEquals(2, sepNodes.size)
        assertTrue(sepNodes.all { it is MapNode.Place })
    }

    test("cluster keys z/x/y remain stable across viewport pans") {
        val places = listOf(
            place(id = "p1", name = "Paris A", lat = 48.8584, lon = 2.2945, prominence = 1),
            place(id = "p2", name = "Paris B", lat = 48.8606, lon = 2.3376, prominence = 2),
            place(id = "p3", name = "Paris C", lat = 48.8530, lon = 2.3499, prominence = 3),
        )
        val index = ExploreIndex(places)

        val viewport1 = GeoBounds(47.0, 0.0, 50.0, 5.0)
        val viewport2 = GeoBounds(48.0, 1.5, 51.0, 6.0)
        val viewport3 = GeoBounds(46.5, -2.0, 49.5, 3.0)

        val key1 = (index.nodes(ExploreQuery(bounds = viewport1), ExploreState.EMPTY, zoom = 6).single() as MapNode.Cluster).key
        val key2 = (index.nodes(ExploreQuery(bounds = viewport2), ExploreState.EMPTY, zoom = 6).single() as MapNode.Cluster).key
        val key3 = (index.nodes(ExploreQuery(bounds = viewport3), ExploreState.EMPTY, zoom = 6).single() as MapNode.Cluster).key

        assertEquals(key1, key2)
        assertEquals(key2, key3)
    }

    test("filters and sorts place unknown dates and unmapped distances last") {
        val a = place(id = "a", name = "Łódź", lat = 51.75, lon = 19.45, prominence = 30, rarity = RarityTier.COMMON)
        val b = place(id = "b", name = "Kraków", lat = 50.06, lon = 19.94, prominence = 10, rarity = RarityTier.MYTHIC)
        val c = place(id = "c", name = "Gdańsk", lat = null, lon = null, prominence = 20, rarity = null)
        val index = ExploreIndex(listOf(a, b, c))
        val state = ExploreState(
            evidencesByPlace = mapOf(
                "a" to listOf(PlaceEvidence("e1", "a", EvidencePrecision.EXACT_DAY, LocalDate(2025, 5, 1), LocalDate(2025, 5, 1))),
                "b" to listOf(PlaceEvidence("e2", "b", EvidencePrecision.UNKNOWN)),
            ),
            wantEpisodesByPlace = mapOf(
                "a" to listOf(WantEpisode("w1", "a", wantedOn = LocalDate(2026, 1, 10))),
                "c" to listOf(WantEpisode("w2", "c", wantedOn = LocalDate(2026, 2, 1), wantedAtUncertain = true)),
            ),
        )

        // Diacritic-insensitive search
        val search = index.query(ExploreQuery(filter = ExploreFilter(queryText = "lodz")), state)
        assertEquals(listOf("a"), search.ids)

        // Rarity sort: MYTHIC -> COMMON -> null
        val byRarity = index.query(ExploreQuery(sort = ExploreSort.RARITY), state)
        assertEquals(listOf("b", "a", "c"), byRarity.ids)

        // Date inked: dated first, unknown/un-inked last
        val byInked = index.query(ExploreQuery(sort = ExploreSort.DATE_INKED), state)
        assertEquals("a", byInked.ids.first())

        // Date wanted: known open want first, uncertain/un-wanted last
        val byWanted = index.query(ExploreQuery(sort = ExploreSort.DATE_WANTED), state)
        assertEquals("a", byWanted.ids.first())

        // Distance sort: unmapped last
        val byDist = index.query(ExploreQuery(sort = ExploreSort.DISTANCE, origin = GeoPoint(50.06, 19.94)), state)
        assertEquals(listOf("b", "a", "c"), byDist.ids)
    }
})

private fun place(
    id: String,
    name: String,
    lat: Double?,
    lon: Double?,
    prominence: Int,
    rarity: RarityTier? = RarityTier.UNCOMMON,
): ExplorePlace = ExplorePlace(
    id = id,
    name = name,
    lat = lat,
    lon = lon,
    categoryCode = "LANDMARK",
    unescoKind = null,
    rarity = rarity,
    prominence = prominence,
    countryIso3 = listOf("POL"),
    setCodes = listOf("WORLD_ICONS"),
    artKey = "sight-$id",
    componentCount = 1,
    componentPoints = emptyList(),
    autoVisit = AutoVisitMode.SUGGEST,
)

private fun randomBounds(rng: Random): GeoBounds {
    val lat1 = rng.nextDouble(-75.0, 75.0)
    val lat2 = rng.nextDouble(-75.0, 75.0)
    val south = minOf(lat1, lat2)
    val north = maxOf(lat1, lat2)
    val west = rng.nextDouble(-180.0, 180.0)
    val east = rng.nextDouble(-180.0, 180.0)
    return GeoBounds(south, west, north, east)
}

internal fun syntheticCatalogue(
    seed: Int,
    count: Int,
    unmappedCount: Int = 0,
    serialCount: Int = 0,
): List<ExplorePlace> {
    val rng = Random(seed)
    val rarities = RarityTier.entries
    val unescoKinds = UnescoKind.entries
    val countries = listOf("POL", "FRA", "JPN", "USA", "BRA", "FJI", "NOR", "AUS")
    val continents = listOf("EU", "AS", "NA", "SA", "OC", "AF")
    val sets = listOf("WORLD_ICONS", "UNESCO", "NATURAL_WONDERS")

    return List(count) { i ->
        val isUnmapped = i < unmappedCount
        val isSerial = !isUnmapped && i < unmappedCount + serialCount
        val lat = if (isUnmapped) null else rng.nextDouble(-70.0, 70.0)
        val lon = if (isUnmapped) null else rng.nextDouble(-180.0, 180.0)
        val components = if (isSerial) {
            List(3) {
                GeoPoint(
                    lat = (lat!! + rng.nextDouble(-8.0, 8.0)).coerceIn(-80.0, 80.0),
                    lon = Geodesic.normalizeLon(lon!! + rng.nextDouble(-15.0, 15.0)),
                )
            }
        } else {
            emptyList()
        }
        ExplorePlace(
            id = "place-$i",
            name = "Place $i",
            lat = lat,
            lon = lon,
            categoryCode = if (i % 3 == 0) "CASTLE" else "MONUMENT",
            unescoKind = if (i % 2 == 0) unescoKinds[i % unescoKinds.size] else null,
            rarity = if (i % 7 == 0) null else rarities[i % rarities.size],
            prominence = rng.nextInt(1, 2000),
            countryIso3 = listOf(countries[i % countries.size]),
            setCodes = listOf(sets[i % sets.size]),
            artKey = "sight-place-$i",
            componentCount = maxOf(1, components.size),
            componentPoints = components,
            autoVisit = AutoVisitMode.entries[i % AutoVisitMode.entries.size],
            continentCodes = listOf(continents[i % continents.size]),
        )
    }
}

internal fun syntheticState(places: List<ExplorePlace>, seed: Int): ExploreState {
    val rng = Random(seed)
    val been = HashSet<String>()
    val evidences = HashMap<String, List<PlaceEvidence>>()
    val wants = HashMap<String, List<WantEpisode>>()

    for (p in places) {
        val roll = rng.nextInt(10)
        if (roll < 3) {
            been.add(p.id)
            val d = LocalDate(2020 + rng.nextInt(6), 1 + rng.nextInt(12), 1 + rng.nextInt(28))
            evidences[p.id] = listOf(PlaceEvidence("ev-${p.id}", p.id, EvidencePrecision.EXACT_DAY, d, d))
        }
        if (roll == 2 || roll == 4) {
            wants[p.id] = listOf(WantEpisode("w-${p.id}", p.id, wantedOn = LocalDate(2026, 6, 1)))
        }
    }
    return ExploreState(
        footprintBeenIds = been,
        evidencesByPlace = evidences,
        wantEpisodesByPlace = wants,
    )
}
