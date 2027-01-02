package io.tripventory.compose.explore.lens

import io.tripventory.shared.domain.RarityTier
import io.tripventory.shared.explore.AutoVisitMode
import io.tripventory.shared.explore.ExploreFilter
import io.tripventory.shared.explore.ExplorePlace
import io.tripventory.shared.explore.ExploreState
import io.tripventory.shared.explore.ExploreStatusFilter
import io.tripventory.compose.explore.map.MapCameraState
import io.tripventory.shared.explore.GeoPoint
import io.tripventory.shared.explore.Geodesic
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ExploreLensTest {

    @Test
    fun `radius selection follows a panned map only after location falls back`() {
        val original = GeoPoint(10.0, 20.0)
        val panned = GeoPoint(30.0, 40.0)
        val fallback = AroundMeSession(id = 1, origin = original)
        assertEquals(fallback.copy(origin = panned, radiusIndex = 2), fallback.withRadius(2, panned))
        assertEquals(fallback.copy(radiusIndex = 2), fallback.withRadius(2, null))
        val device = fallback.copy(locationResolved = true)
        assertEquals(device.copy(radiusIndex = 2), device.withRadius(2, panned))
        val pending = AroundMeSession(id = 2)
        assertEquals(pending.copy(radiusIndex = 2), pending.withRadius(2, panned))
    }

    @Test
    fun `drawn perimeter stays at the requested spherical radius in every direction`() {
        val origins = listOf(GeoPoint(27.1751, 78.0421), GeoPoint(0.0, 179.99), GeoPoint(84.5, 15.0))
        val radians = PI / 180.0
        for (origin in origins) for (radius in aroundMeRadiiMeters) {
            for (bearing in 0 until 360 step 15) {
                val point = geodesicDestination(origin, bearing.toDouble(), radius)
                val dLat = (point.lat - origin.lat) * radians
                val dLon = (point.lon - origin.lon) * radians
                val a = sin(dLat / 2) * sin(dLat / 2) +
                    cos(origin.lat * radians) * cos(point.lat * radians) * sin(dLon / 2) * sin(dLon / 2)
                val distance = 2 * Geodesic.EARTH_RADIUS_M * asin(sqrt(a.coerceIn(0.0, 1.0)))
                assertTrue(point.isValid)
                assertTrue(abs(distance - radius) < 0.01, "$origin $bearing: ${distance}m != ${radius}m")
            }
        }
        val dateline = geodesicDestination(GeoPoint(0.0, 179.99), 90.0, 10_000.0)
        assertTrue(dateline.lon in -180.0..-179.0)
    }

    @Test
    fun `compass points round to the nearest sector and wrap at north`() {
        val points = listOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
        points.forEachIndexed { index, point ->
            val centre = index * 45.0
            assertEquals(point, compassPoint(centre), "centre at $centre")
            assertEquals(point, compassPoint(centre + 22.49), "just below upper boundary")
            assertEquals(points[(index + 1) % points.size], compassPoint(centre + 22.5), "at upper boundary")
        }
        assertEquals("N", compassPoint(360.0))
        assertEquals("NW", compassPoint(-45.0))
    }

    @Test
    fun `around me finds places across the antimeridian in distance order`() {
        val index = exploreIndex(
            place("west", lat = -16.8, lon = -179.99),
            place("east", lat = -16.8, lon = 179.99),
        )

        val hits = aroundMeHits(
            index = index,
            filter = ExploreFilter(),
            state = ExploreState(),
            origin = GeoPoint(-16.8, 179.98),
            radiusMeters = 20_000.0,
        )

        assertEquals(listOf("east", "west"), hits.map { it.placeId })
        assertTrue(hits.all { it.distanceMeters <= 20_000.0 })
    }

    @Test
    fun `around me handles a near-polar place and highlights nearest uncollected`() {
        val index = exploreIndex(
            place("collected", lat = 89.99, lon = 0.0),
            place("uncollected", lat = 89.995, lon = 180.0),
        )
        val state = ExploreState(footprintBeenIds = setOf("collected"))

        val hits = aroundMeHits(
            index = index,
            filter = ExploreFilter(),
            state = state,
            origin = GeoPoint(89.99, 0.0),
            radiusMeters = 10_000.0,
        )

        assertEquals(listOf("collected", "uncollected"), hits.map { it.placeId })
        assertNull(nearestUncollectedPlaceId(hits, null), "Public results do not prove an uncollected place")
        assertEquals("uncollected", nearestUncollectedPlaceId(hits, state))
    }

    @Test
    fun `around me reuses eligible ids across radii and invalidates on filters or state`() {
        val index = exploreIndex(
            place("near", lat = 0.01, lon = 0.0),
            place("far", lat = 0.10, lon = 0.0),
            place("other-category", lat = 0.005, lon = 0.0, categoryCode = "NATURAL_SITE"),
        )
        val origin = GeoPoint(0.0, 0.0)
        val filter = ExploreFilter(categories = setOf("LANDMARK"))
        val state = ExploreState()
        val eligible = aroundMeEligibleIds(index, filter, state)
        assertEquals(listOf("near"), aroundMeHits(index, eligible, origin, 5_000.0).map { it.placeId })
        assertEquals(listOf("near", "far"), aroundMeHits(index, eligible, origin, 20_000.0).map { it.placeId })
        assertEquals(aroundMeHits(index, filter, state, origin, 20_000.0),
            aroundMeHits(index, eligible, origin, 20_000.0))

        val collectedFilter = filter.copy(status = ExploreStatusFilter.BEEN)
        val collectedState = ExploreState(footprintBeenIds = setOf("far"))
        val refreshed = aroundMeEligibleIds(index, collectedFilter, collectedState)
        assertEquals(listOf("far"), aroundMeHits(index, refreshed, origin, 20_000.0).map { it.placeId })
        assertTrue(aroundMeHits(index, refreshed, null, 20_000.0).isEmpty())
    }

    @Test
    fun `around me offers the next radius when the current one is empty`() {
        val index = exploreIndex(place("distant", lat = 12.0, lon = 0.0))

        val hits = aroundMeHits(
            index = index,
            filter = ExploreFilter(),
            state = ExploreState(),
            origin = GeoPoint(0.0, 0.0),
            radiusMeters = aroundMeRadiiMeters[0],
        )

        assertTrue(hits.isEmpty())
        assertEquals(1, nextAroundMeRadiusIndex(0))
        assertEquals(null, nextAroundMeRadiusIndex(aroundMeRadiiMeters.lastIndex))
    }

    @Test
    fun `surprise pick is seeded reproducibly and avoids recent places`() {
        val candidates = (0 until 12).map { "place-$it" }

        val first = assertNotNull(surpriseMePlaceId(candidates, seed = 7, recentIds = emptyList()))
        val repeated = surpriseMePlaceId(candidates, seed = 7, recentIds = emptyList())
        val afterFirst = assertNotNull(surpriseMePlaceId(candidates, seed = 7, recentIds = listOf(first)))

        assertEquals(first, repeated)
        assertNotEquals(first, afterFirst)

        val recent = candidates.take(10)
        val afterTen = assertNotNull(surpriseMePlaceId(candidates, seed = 7, recentIds = recent))
        assertTrue(afterTen !in recent)
    }

    @Test
    fun `surprise has no selection without candidates`() {
        assertNull(surpriseMePlaceId(emptyList(), seed = 7, recentIds = listOf("earlier")))
    }

    @Test
    fun `surprise keeps current facets but always searches uncollected places`() {
        val index = exploreIndex(
            place("filtered-collected", lat = 0.0, lon = 0.0, categoryCode = "LANDMARK"),
            place("filtered-uncollected", lat = 0.0, lon = 1.0, categoryCode = "LANDMARK"),
            place("other-category", lat = 0.0, lon = 2.0, categoryCode = "MUSEUM"),
        )
        val filter = ExploreFilter(
            status = ExploreStatusFilter.BEEN,
            categories = setOf("LANDMARK"),
        )

        assertTrue(uncollectedPlaceIds(index, filter, null).isEmpty(), "Unknown private state is not an empty footprint")
        val ids = uncollectedPlaceIds(index, filter, ExploreState(footprintBeenIds = setOf("filtered-collected")))

        assertEquals(listOf("filtered-uncollected"), ids)
    }

    private fun exploreIndex(vararg places: ExplorePlace) = io.tripventory.shared.explore.ExploreIndex(places.toList())

    private fun place(
        id: String,
        lat: Double,
        lon: Double,
        categoryCode: String = "LANDMARK",
    ) = ExplorePlace(
        id = id,
        name = id,
        lat = lat,
        lon = lon,
        categoryCode = categoryCode,
        unescoKind = null,
        rarity = RarityTier.RARE,
        prominence = id.hashCode(),
        countryIso3 = listOf("TST"),
        setCodes = emptyList(),
        artKey = null,
        componentCount = 1,
        componentPoints = emptyList(),
        autoVisit = AutoVisitMode.OFF,
    )

    @Test
    fun `locate returns to the traveller before it switches the lens off`() {
        val home = GeoPoint(45.5, 10.7)
        val session = AroundMeSession(id = 1, origin = home, locationResolved = true, radiusIndex = 1)
        assertEquals(false, session.shouldReturn(home, aroundMeZoom(1)))
        // Surprise Me: another country. Then a small pan and a zoom out around the same centre.
        assertEquals(true, session.shouldReturn(GeoPoint(-13.16, -72.54), aroundMeZoom(1)))
        assertEquals(true, session.shouldReturn(GeoPoint(45.55, 10.7), aroundMeZoom(1)))
        assertEquals(true, session.shouldReturn(home, 5.0))
        assertEquals(false, AroundMeSession(id = 2).shouldReturn(home, 5.0), "A pending request can still be cancelled")
        // The denied fallback never framed the map itself, so its zoom is not a reason to retry.
        assertEquals(false, AroundMeSession(id = 3, origin = home).shouldReturn(home, 5.0))
    }

    @Test
    fun `around me frames the whole ring on a narrow phone`() {
        val camera = MapCameraState(GeoPoint(45.5, 10.7), 10.0)
        camera.updateViewport(androidx.compose.ui.unit.IntSize(366, 438), 1f)
        for (radiusIndex in aroundMeRadiiMeters.indices) {
            val origin = GeoPoint(45.5, 10.7)
            camera.moveTo(origin, aroundMeZoom(radiusIndex, origin, camera))
            val edge = camera.project(geodesicDestination(origin, 90.0, aroundMeRadiiMeters[radiusIndex]))
            assertTrue(edge.x < 366f, "Radius $radiusIndex must stay inside the map, was ${edge.x}")
        }
    }
}
