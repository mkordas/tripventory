package io.tripventory.compose.motion.map

import io.tripventory.compose.map.WorldMapRing
import io.tripventory.compose.map.WorldMapProjection
import io.tripventory.shared.domain.GeoCoordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MotionMapModelTest {
    private fun ring(key: String, minLon: Float, maxLon: Float, minLat: Float, maxLat: Float) = WorldMapRing(
        key,
        floatArrayOf(minLon, minLat, maxLon, minLat, maxLon, maxLat, minLon, maxLat),
        minLon, maxLon, minLat, maxLat,
    )

    private val atlas = listOf(
        ring("FR", -5f, 8f, 42f, 51f),
        ring("FR", -54f, -51f, 2f, 6f), // overseas fragment: split territory
        ring("MC", 7.4f, 7.44f, 43.72f, 43.75f), // tiny country
        ring("RU", 30f, 180f, 50f, 70f), // multipolygon crossing the antimeridian
        ring("RU", -180f, -170f, 64f, 70f),
        ring("FJ", 177f, 180f, -19f, -16f),
        ring("FJ", -180f, -178f, -17f, -16f),
    )

    private fun spec(vararg c: MotionMapCountry, audience: MotionMapAudience = MotionMapAudience.PERSONAL_AGGREGATE, redact: Boolean = false, pins: List<MotionMapPin> = emptyList(), routes: List<MotionMapRoute> = emptyList()) =
        MotionMapSpec(audience, c.toList(), pins, routes, redact)

    private fun frame(s: MotionMapSpec, p: Int) = MotionMapModel.frame(s, atlas, p, 1000f, 600f)

    @Test
    fun startsAtWorldViewAndIsDeterministic() {
        val s = spec(MotionMapCountry("FR", "France"))
        val f0 = frame(s, 0)
        assertEquals(1f, f0.viewport.zoom)
        assertTrue(f0.fills.isEmpty())
        assertEquals(frame(s, 640).signature(), frame(s, 640).signature())
    }

    @Test
    fun offsetRouteCalloutsAvoidPinsAndPrioritizeRecentEntries() {
        val width = 1000f
        val height = width / WorldMapProjection.ASPECT_RATIO
        val pins = (0..15).map { i ->
            MotionMapPin("pin$i", GeoCoordinate(0.0, i * 0.02), "Route endpoint $i")
        }
        val spec = MotionMapSpec(MotionMapAudience.PUBLIC_EDITORIAL, emptyList(), pins, fitToCountries = false)
        val frame = MotionMapModel.frame(spec, atlas, 1000, width, height, 42f, offsetPinLabels = true)
        assertEquals("pin:pin0", frame.labels.first().id)
        assertTrue(frame.labels.size < pins.size, "a dense cluster should suppress weaker labels")
        for (box in frame.labels) {
            assertTrue(box.height >= 56f, "labels retain a legible layout height")
            assertTrue(frame.pins.none { (_, p) ->
                p.first * width in box.x..(box.x + box.width) && p.second * height in box.y..(box.y + box.height)
            }, "label must not cover any endpoint")
        }
        assertEquals(frame, MotionMapModel.frame(spec, atlas, 1000, width, height, 42f, offsetPinLabels = true))
    }

    @Test
    fun countriesFillSequentiallyInSpecOrder() {
        val s = spec(MotionMapCountry("FR"), MotionMapCountry("MC"))
        val mid = frame(s, 650)
        assertEquals(listOf("FR"), mid.fills.map { it.key })
        val end = frame(s, 1000)
        assertEquals(listOf("FR", "MC"), end.fills.map { it.key })
        assertTrue(end.fills.all { it.alphaPermille == 1000 })
    }

    @Test
    fun splitTerritoryFillsEveryRing() {
        assertEquals(listOf(0, 1), frame(spec(MotionMapCountry("FR")), 1000).fills.single().ringIndices)
    }

    @Test
    fun tinyCountryZoomIsBoundedByMinimumSpan() {
        val f = frame(spec(MotionMapCountry("MC")), 1000)
        assertTrue(f.viewport.zoom > 1f)
        assertTrue(f.viewport.zoom <= 40f)
    }

    @Test
    fun antimeridianArcStaysCompact() {
        val (w, e) = MotionMapModel.minimalLongitudeArc(listOf(177.0 to 180.0, -180.0 to -178.0))
        assertEquals(177.0, w)
        assertEquals(182.0, e)
        val fiji = frame(spec(MotionMapCountry("FJ")), 1000)
        assertTrue(fiji.viewport.zoom > 5f, "Fiji must not zoom out to the whole world, was ${fiji.viewport.zoom}")
        val ru = MotionMapModel.minimalLongitudeArc(listOf(30.0 to 180.0, -180.0 to -170.0))
        assertEquals(30.0, ru.first)
        assertEquals(190.0, ru.second)
    }

    @Test
    fun missingOutlineFallsBackToPointOrTextNeverBorders() {
        val s = spec(MotionMapCountry("XX", "Nowhere", GeoCoordinate(10.0, 10.0)), MotionMapCountry("YY", "Nameless"))
        val f = frame(s, 1000)
        assertTrue(f.fills.isEmpty())
        assertEquals(listOf(MotionMapFallback.POINT, MotionMapFallback.TEXT), f.fallbacks.map { it.kind })
    }

    @Test
    fun redactedNamesDropLabelsPinsAndRoutes() {
        val pin = MotionMapPin("p", GeoCoordinate(48.0, 2.0), "Paris")
        val route = MotionMapRoute("r", GeoCoordinate(48.0, 2.0), GeoCoordinate(40.0, -74.0))
        val f = frame(spec(MotionMapCountry("FR", "France"), audience = MotionMapAudience.PUBLIC_EDITORIAL, redact = true, pins = listOf(pin), routes = listOf(route)), 1000)
        assertTrue(f.labels.isEmpty() && f.pins.isEmpty() && f.traces.isEmpty())
        assertEquals(1, f.droppedPins)
        assertEquals(1, f.droppedRoutes)
    }

    @Test
    fun personalAggregateNeverTracesRoutes() {
        val route = MotionMapRoute("r", GeoCoordinate(48.0, 2.0), GeoCoordinate(40.0, -74.0))
        val f = frame(spec(MotionMapCountry("FR"), routes = listOf(route)), 1000)
        assertTrue(f.traces.isEmpty())
        assertEquals(1, f.droppedRoutes)
    }

    @Test
    fun editorialRouteTraceGrowsAndSplitsAtAntimeridian() {
        val route = MotionMapRoute("r", GeoCoordinate(35.7, 139.7), GeoCoordinate(34.0, -118.2))
        val s = spec(MotionMapCountry("FR"), audience = MotionMapAudience.PUBLIC_EDITORIAL, routes = listOf(route))
        val half = frame(s, 650).traces.single().strokes.sumOf { it.size }
        val full = frame(s, 1000).traces.single()
        assertTrue(half in 1 until full.strokes.sumOf { it.size })
        assertTrue(full.strokes.size >= 2, "dateline crossing must be split into strokes")
    }

    @Test
    fun overlappingLabelsAreRankedByFillOrderAndOverflowIsTruncated() {
        val a = MotionMapCountry("FR", "France")
        val b = MotionMapCountry("MC", "Monaco")
        val f = frame(spec(a, b), 1000)
        // Monaco sits on top of France's label at world scale or after zoom; the earlier country always wins.
        assertTrue(f.labels.first().id == "country:FR")
        val longName = frame(spec(MotionMapCountry("FR", "The Very Long Official Name Of A Republic That Never Ends Anywhere")), 1000)
        val l = longName.labels.single()
        assertTrue(l.truncated && l.text.endsWith("…") && l.x >= 0f && l.x + l.width <= 1000f)
    }

    @Test
    fun reducedMotionFrameShowsEverythingAtFullProgress() {
        val s = spec(MotionMapCountry("FR"), MotionMapCountry("MC"))
        assertTrue(frame(s, 1000).fills.all { it.alphaPermille == 1000 })
    }
}
