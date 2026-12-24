package io.tripventory.shared.explore

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WonderDensityTest {
    @Test
    fun `aggregation counts exact distinct filtered IDs once`() {
        val cells = WonderDensity.aggregate(
            listOf(
                WonderDensityPoint("a", GeoPoint(0.0, 0.0)),
                WonderDensityPoint("a", GeoPoint(12.0, 12.0)),
                WonderDensityPoint("b", GeoPoint(0.01, 0.01)),
                WonderDensityPoint("c", GeoPoint(12.0, 12.0)),
            ),
            zoom = 10,
        )

        assertEquals(3, cells.sumOf { it.count })
        assertEquals(setOf("a", "b", "c"), cells.flatMap { it.memberIds }.toSet())
        assertEquals(listOf("a", "b"), cells.first { it.count == 2 }.memberIds)
        assertTrue(cells.all { it.zoom == 10 && it.cellSizeDp == WonderDensity.CELL_SIZE_DP })
    }

    @Test
    fun `neighbouring points across the antimeridian share one cell`() {
        val cells = WonderDensity.aggregate(
            listOf(
                WonderDensityPoint("west", GeoPoint(0.0, -179.96)),
                WonderDensityPoint("east", GeoPoint(0.0, 179.96)),
            ),
            zoom = 10,
        )

        assertEquals(1, cells.size)
        assertEquals(2, cells.single().count)
        assertEquals(listOf("east", "west"), cells.single().memberIds)
        assertEquals(-180.0, cells.single().anchor.lon)
    }

    @Test
    fun `grid anchor is stable for distinct filtered members of a cell`() {
        val west = WonderDensity.aggregate(listOf(WonderDensityPoint("a", GeoPoint(0.0, -0.02))), 10).single()
        val east = WonderDensity.aggregate(listOf(WonderDensityPoint("b", GeoPoint(0.0, 0.02))), 10).single()
        assertEquals(west.key, east.key)
        assertEquals(west.anchor, east.anchor)
        assertEquals(GeoPoint(0.0, 0.0), west.anchor)
        assertEquals(west.areaSquareKm, east.areaSquareKm)
    }

    @Test
    fun `density is normalized by the exact area of the same labelled cell`() {
        val cell = WonderDensity.aggregate(
            listOf(
                WonderDensityPoint("a", GeoPoint(45.0, 8.0)),
                WonderDensityPoint("b", GeoPoint(45.01, 8.01)),
            ),
            zoom = 8,
        ).single()

        assertTrue(cell.areaSquareKm > 0.0)
        assertTrue(
            abs(cell.count * 1_000.0 / cell.areaSquareKm - cell.placesPerThousandSquareKm) <= 0.000001
        )
    }

    @Test
    fun `density inputs remain stable when a cell intersects the viewport edge`() {
        val places = listOf(place("inside", 0.0, 0.0), place("outside", 0.01, 0.01))
        val index = ExploreIndex(places)
        val state = ExploreState.EMPTY
        val viewport = GeoBounds(south = -0.001, west = -0.001, north = 0.001, east = 0.001)

        assertEquals(listOf("inside"), index.query(ExploreQuery(bounds = viewport), state).mappedIds)
        val points = WonderDensity.filteredPoints(index, ExploreFilter(), state)
        val first = WonderDensity.aggregate(points, zoom = 10)
        val repeated = WonderDensity.aggregate(points, zoom = 10)

        assertEquals(listOf("inside", "outside"), points.map { it.id })
        assertEquals(1, first.size)
        assertEquals(2, first.single().count)
        assertEquals(first, repeated)
    }

    @Test
    fun `polar rows clamp without wrapping and retain finite area`() {
        val cells = WonderDensity.aggregate(
            listOf(
                WonderDensityPoint("north", GeoPoint(90.0, 0.0)),
                WonderDensityPoint("north-edge", GeoPoint(Geodesic.MAX_MERCATOR_LAT, 0.0)),
                WonderDensityPoint("south", GeoPoint(-90.0, 0.0)),
                WonderDensityPoint("south-edge", GeoPoint(-Geodesic.MAX_MERCATOR_LAT, 0.0)),
            ),
            zoom = 18,
        )
        assertEquals(2, cells.size)
        val (north, south) = cells
        assertEquals("0", north.key.substringAfter(':'))
        assertEquals((1 shl 19).toString(), south.key.substringAfter(':'))
        assertEquals(listOf("north", "north-edge"), north.memberIds)
        assertEquals(listOf("south", "south-edge"), south.memberIds)
        assertTrue(cells.all {
            it.areaSquareKm.isFinite() && it.areaSquareKm > 0.0 && it.placesPerThousandSquareKm.isFinite()
        })
        assertTrue(abs(north.areaSquareKm - south.areaSquareKm) <= north.areaSquareKm * 1e-8)
        assertTrue(north.anchor.lat < Geodesic.MAX_MERCATOR_LAT)
        assertTrue(south.anchor.lat > -Geodesic.MAX_MERCATOR_LAT)
    }

    private fun place(id: String, lat: Double, lon: Double) = ExplorePlace(
        id = id,
        name = id,
        lat = lat,
        lon = lon,
        categoryCode = null,
        unescoKind = null,
        rarity = null,
        prominence = 0,
        countryIso3 = emptyList(),
        setCodes = emptyList(),
        artKey = null,
        componentCount = 0,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
    )
}
