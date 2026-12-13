package io.tripventory.shared.explore

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFailsWith

class ExploreRegressionTest {
    private fun place(id: String, lat: Double, lon: Double, rank: Int = 1): ExplorePlace =
        ExplorePlace(id, id, lat, lon, null, null, null, rank, emptyList(), emptyList(), null, 0, emptyList(), AutoVisitMode.OFF)

    @Test
    fun datelineEndpointsAreEquivalent() {
        val points = listOf(GeoPoint(0.0, 180.0), GeoPoint(1.0, -180.0))
        val bounds = GeoBounds.fromPoints(points)
        assertTrue(points.all { bounds.contains(it) })
        assertTrue(GeoBounds(0.0, 170.0, 2.0, 180.0).intersects(GeoBounds(0.0, -180.0, 2.0, -170.0)))
    }

    @Test
    fun corridorCanBowPastEndpointLatitude() {
        val a = GeoPoint(60.0, -80.0)
        val b = GeoPoint(60.0, 80.0)
        val poleward = Geodesic.closestPointOnSegment(GeoPoint(89.0, 0.0), a, b).first
        assertTrue(poleward.lat > 80.0)
        val index = ExploreIndex(listOf(place("polar", poleward.lat, poleward.lon)))
        assertEquals(listOf("polar"), index.along(listOf(a, b), 100.0).map { it.placeId })
    }

    @Test
    fun expandedCellsCannotOverlapAdjacentMarkers() {
        val zoom = 16
        val world = 256.0 * (1L shl zoom)
        fun at(id: String, x: Double, rank: Int) = place(id, 0.0, x / world * 360.0 - 180.0, rank)
        val index = ExploreIndex(listOf(at("a", 5.0, 1), at("b", 60.0, 2), at("c", 66.0, 3)))
        val nodes = index.nodes(ExploreQuery(), ExploreState.EMPTY, zoom)
        assertEquals(3, nodes.sumOf { if (it is MapNode.Cluster) it.total else 1 })
        val rendered = nodes.map {
            when (it) {
                is MapNode.Place -> requireNotNull(it.anchor)
                is MapNode.Cluster -> GeoPoint(it.lat, it.lon)
            }
        }
        for (i in rendered.indices) for (j in i + 1 until rendered.size) {
            val dx = kotlin.math.abs(Geodesic.mercatorX(rendered[i].lon) - Geodesic.mercatorX(rendered[j].lon)) * world
            assertTrue(dx >= 28.0)
        }
    }

    @Test
    fun partialEvidenceDoesNotEraseFootprint() {
        val state = ExploreState(
            footprintBeenIds = setOf("p"),
            evidencesByPlace = mapOf("p" to listOf(PlaceEvidence("e", "p", EvidencePrecision.UNKNOWN, active = false))),
            isPartial = true,
        )
        assertEquals(InkState.INKED, state.inkStateOf("p"))
        assertTrue(state.project("p").isBeenUncertain)
        assertEquals(InkState.GHOST, state.copy(isPartial = false).inkStateOf("p"))
    }

    @Test
    fun componentIdentityAndNearestDistanceAreIndependentOfAnchor() {
        val serial = place("serial", 0.0, 20.0).copy(
            componentPoints = listOf(GeoPoint(999.0, 0.0), GeoPoint(0.0, 0.1)),
            componentCount = 2,
        )
        val index = ExploreIndex(listOf(serial, place("other", 0.0, 1.0)))
        assertEquals(1, index.componentMarkersForPlace("serial").single().componentIndex)
        assertEquals(listOf("serial", "other"), index.query(ExploreQuery(sort = ExploreSort.DISTANCE, origin = GeoPoint(0.0, 0.0)), ExploreState.EMPTY).ids)
    }

    @Test
    fun internationalSearchAndDuplicateIds() {
        val names = listOf("İstanbul", "Hội An", "Đà Nẵng", "Þingvellir", "Bản Giốc", "Cafe\u0301")
        val searches = listOf("Istanbul", "Hoi An", "Da Nang", "Thingvellir", "Ban Gioc", "Cafe")
        val places = names.mapIndexed { i, name -> place("p$i", 0.0, 0.0).copy(name = name) }
        val index = ExploreIndex(places)
        searches.forEachIndexed { i, query ->
            assertEquals(listOf("p$i"), index.query(ExploreQuery(filter = ExploreFilter(queryText = query)), ExploreState.EMPTY).ids)
        }
        assertFailsWith<IllegalArgumentException> { ExploreIndex(listOf(places[0], places[0])) }
    }

    @Test
    fun historicalUncertaintyIsExplicit() {
        val start = LocalDate(2025, 1, 1)
        val cutoff = LocalDate(2025, 6, 1)
        val state = ExploreState(
            evidencesByPlace = mapOf("p" to listOf(PlaceEvidence("e", "p", EvidencePrecision.YEAR, start, LocalDate(2025, 12, 31)))),
            wantEpisodesByPlace = mapOf(
                "p" to listOf(WantEpisode("w", "p", start)),
                "q" to listOf(WantEpisode("wq", "q", start, wantedAtUncertain = true)),
            ),
        )
        val historical = state.projectAt(cutoff)
        assertEquals(setOf("p"), historical.uncertainBeenPlaceIds)
        assertEquals(setOf("p"), historical.uncertainFulfilmentPlaceIds)
        assertEquals(setOf("q"), historical.uncertainWantPlaceIds)
    }

    @Test
    fun randomRenderedNodesRespectSpacingAndCoverage() {
        val rng = kotlin.random.Random(805)
        for (zoom in listOf(0, 3, 10, 15, 18)) {
            val world = 256.0 * (1L shl zoom)
            val points = List(180) { i ->
                val x = rng.nextDouble(-180.0, 180.0)
                val center = if (i % 2 == 0) 0.0 else 180.0
                place("p$i", 0.0, Geodesic.normalizeLon(center + x * 360.0 / world), i)
            }
            val nodes = ExploreIndex(points).nodes(ExploreQuery(), ExploreState.EMPTY, zoom)
            val covered = nodes.flatMap {
                when (it) {
                    is MapNode.Place -> listOf(it.id)
                    is MapNode.Cluster -> it.memberIds
                }
            }
            assertEquals(points.map { it.id }.sorted(), covered.sorted())
            val anchors = nodes.map {
                when (it) {
                    is MapNode.Place -> requireNotNull(it.anchor)
                    is MapNode.Cluster -> GeoPoint(it.lat, it.lon)
                }
            }
            for (i in anchors.indices) for (j in i + 1 until anchors.size) {
                val dx = kotlin.math.abs(Geodesic.mercatorX(anchors[i].lon) - Geodesic.mercatorX(anchors[j].lon)) * world
                val wrapped = minOf(dx, world - dx)
                assertTrue(wrapped >= 28.0 - 1e-6, "Overlapping rendered nodes at zoom $zoom")
            }
        }
    }

    @Test
    fun evidenceCannotFulfilAnotherPlaceOrUseUnknownCloseDate() {
        val date = LocalDate(2025, 1, 1)
        val later = LocalDate(2025, 1, 2)
        val want = WantEpisode("w", "p", date, wantedAtEpochMs = 100L, closedAtEpochMs = 200L)
        val wrongPlace = PlaceEvidence("e", "q", EvidencePrecision.EXACT_DAY, later, later)
        val correctPlace = wrongPlace.copy(placeId = "p")
        assertEquals(EvidenceChronology.DOES_NOT_FULFIL, ExploreState.evaluateChronology(wrongPlace, want))
        assertEquals(EvidenceChronology.INDETERMINATE, ExploreState.evaluateChronology(correctPlace, want))
        assertFailsWith<IllegalArgumentException> { correctPlace.copy(startDate = later, endDate = date) }
    }

    @Test
    fun indexAndStateTakeSnapshotsOfMutableInputs() {
        val components = mutableListOf(GeoPoint(0.0, 2.0))
        val index = ExploreIndex(listOf(place("p", 0.0, 1.0).copy(componentPoints = components)))
        components.clear()
        assertEquals(1, index.componentMarkersForPlace("p").size)
        val footprint = mutableSetOf("p")
        val state = ExploreState(footprintBeenIds = footprint)
        footprint.clear()
        assertEquals(InkState.INKED, state.inkStateOf("p"))
        assertTrue(state.project("p").isBeen)
    }
}
