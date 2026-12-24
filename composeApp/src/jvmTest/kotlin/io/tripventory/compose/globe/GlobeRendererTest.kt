package io.tripventory.compose.globe

import io.tripventory.compose.map.WorldMapData
import io.tripventory.compose.map.WorldMapRing
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class GlobeRendererTest {
    private val square = GlobeFrames.viewport(400, 400, 1f)

    private fun pixel(image: Image, view: GlobeView, latitude: Double, longitude: Double): Int {
        val at = assertNotNull(view.project(GlobeVector.of(latitude, longitude)))
        return Bitmap.makeFromImage(image).getColor(at.x.toInt(), at.y.toInt())
    }

    private fun brightness(color: Int) = (color shr 16 and 255) + (color shr 8 and 255) + (color and 255)
    private fun isLand(color: Int): Boolean = (color shr 16 and 255) > 45 && (color and 255) - (color shr 16 and 255) < 62

    private val places = listOf(
        Triple("Poland", 52.0 to 19.0, true), Triple("Sahara", 23.0 to 10.0, true), Triple("Antarctica", -85.0 to 60.0, true),
        Triple("Siberia across the date line", 66.5 to -179.0 + 360, true), Triple("Australia", -25.0 to 134.0, true),
        Triple("Atlantic", 30.0 to -40.0, false), Triple("Pacific", 10.0 to -179.9, false), Triple("Arctic Ocean", 88.0 to 0.0, false),
        Triple("Caspian Sea", 41.9 to 50.6, false),
    )

    @Test
    fun landAndSeaAreWhereTheyBelongWithAndWithoutFragmentPrograms() {
        for (shaders in listOf(true, false)) for ((name, at, land) in places) {
            val pose = GlobeCameraPose(GlobeVector.of(at.first, at.second), 1.2)
            val renderer = GlobeRenderer(GlobeFrames.rings, allowShaders = shaders)
            assertEquals(shaders, renderer.usesShaders, "Fragment programs must compile on this platform.")
            val image = GlobeFrames.render(GlobeScene(), pose, square, renderer = renderer)
            val color = pixel(image, square.view(pose), at.first, at.second)
            assertEquals(land, isLand(color), "$name (shaders=$shaders) drew ${color.toUInt().toString(16)}")
        }
    }

    @Test
    fun hugeRingsNeverFloodTheOceanFromAnyDirection() {
        // Antarctica, Russia and Canada cross the pole or the date line; a winding error would fill the sea with land.
        for (lat in listOf(-70.0, -20.0, 35.0, 80.0)) for (lon in -180..179 step 30) {
            val pose = GlobeCameraPose(GlobeVector.of(lat, lon.toDouble()), GlobeCameraPose.OVERVIEW_RANGE)
            val view = square.view(pose)
            val image = GlobeFrames.render(GlobeScene(), pose, square, shaders = false)
            for ((name, at, land) in places) {
                val p = GlobeVector.of(at.first, at.second)
                if ((p dot view.eyeDirection) < 0.72) continue
                assertEquals(land, isLand(pixel(image, view, at.first, at.second)), "$name seen from $lat,$lon")
            }
        }
    }

    @Test
    fun nightFollowsTheSubsolarPointAndTheSeason() {
        val june = GlobeScene(subsolarPoint = GlobeFrames.sun("2025-06-21T12:00:00Z"))
        val december = GlobeScene(subsolarPoint = GlobeFrames.sun("2025-12-21T12:00:00Z"))
        for (shaders in listOf(true, false)) {
            fun light(lat: Double, lon: Double, scene: GlobeScene = june): Int {
                val pose = GlobeCameraPose(GlobeVector.of(lat, lon), 0.8)
                return brightness(pixel(GlobeFrames.render(scene, pose, square, shaders = shaders), square.view(pose), lat, lon))
            }
            val noon = light(23.0, 10.0)
            assertTrue(light(-23.0, 135.0) < noon * 0.72, "Australia is dark while the Sahara has noon.")
            assertTrue(light(-82.0, 60.0, december) > light(-82.0, 60.0) * 1.4, "Antarctica has polar day in December and polar night in June.")
            assertTrue(light(82.0, -40.0) > light(82.0, -40.0, december) * 1.4, "Northern Greenland is the other way round.")
        }
        val sun = assertNotNull(june.subsolarPoint).toCoordinate()
        assertEquals(23.4, sun.latitude, 0.2)
        assertTrue(abs(sun.longitude) < 1.5)
    }

    @Test
    fun theSameInputsGiveTheSamePicture() {
        val scene = GlobeFrames.journey(GlobeFrames.AKL, GlobeFrames.LAX, 0.35, GlobeRouteKind.LIVE, GlobeFrames.sun("2025-01-15T05:20:00Z"))
        val pose = GlobeFrames.fitted(scene, square)
        val used = GlobeRenderer(GlobeFrames.rings)
        GlobeFrames.render(GlobeScene(), pose.copy(range = 2.0), square, renderer = used)
        val first = Bitmap.makeFromImage(GlobeFrames.render(scene, pose, square, renderer = used)).readPixels()!!
        val second = Bitmap.makeFromImage(GlobeFrames.render(scene, pose, square)).readPixels()!!
        assertContentEquals(first, second, "Earlier frames must not leave traces; export depends on it.")
    }

    @Test
    fun detailFollowsTheView() {
        val renderer = GlobeRenderer(GlobeFrames.rings, allowShaders = false)
        fun vertices(range: Double, detail: GlobeDetail): Int {
            GlobeFrames.render(GlobeScene(), GlobeCameraPose(GlobeVector.of(50.0, 15.0), range), square, detail = detail, renderer = renderer)
            return renderer.geographyVertices
        }
        val all = GlobeFrames.rings.sumOf { it.vertexCount }
        val world = vertices(GlobeCameraPose.OVERVIEW_RANGE, GlobeDetail.FINE)
        assertTrue(world < all / 3, "From afar most of the $all vertices are below a pixel, drew $world.")
        assertTrue(vertices(GlobeCameraPose.OVERVIEW_RANGE, GlobeDetail.MOVING) < world)
    }

    @Test
    fun everyBundledTerritoryIsOnTheGlobe() {
        val source = WorldMapData.visibleRings()
        assertEquals(source.map { it.countryKey }.toSet(), GlobeFrames.rings.map { it.key }.toSet())
        assertNull(GlobeRings.build(WorldMapRing("XX", floatArrayOf(0f, 0f, 1f, 1f), 0f, 1f, 0f, 1f)), "A degenerate outline is skipped.")
    }

    @Test
    fun aircraftTypesShareOneMappingAndAGenericFallback() {
        val expected = mapOf(
            "A320" to GlobeAircraftShape.AIRBUS_A320, "a21n" to GlobeAircraftShape.AIRBUS_A320, "A333" to GlobeAircraftShape.AIRBUS_A330,
            "A359" to GlobeAircraftShape.AIRBUS_A350, "A388" to GlobeAircraftShape.AIRBUS_A380, "B738" to GlobeAircraftShape.BOEING_737,
            "B38M" to GlobeAircraftShape.BOEING_737, "B744" to GlobeAircraftShape.BOEING_747, "B77W" to GlobeAircraftShape.BOEING_777,
            "B789" to GlobeAircraftShape.BOEING_787, "CRJ9" to GlobeAircraftShape.REGIONAL_JET, "AT76" to GlobeAircraftShape.TURBOPROP,
            "DH8D" to GlobeAircraftShape.TURBOPROP, "C172" to GlobeAircraftShape.LIGHT_PROPELLER,
            null to GlobeAircraftShape.GENERIC_JET, "" to GlobeAircraftShape.GENERIC_JET, "ZZZZ" to GlobeAircraftShape.GENERIC_JET,
        )
        for ((code, shape) in expected) assertEquals(shape, GlobeAircraftShape.forIcao(code), "$code")
        for (shape in GlobeAircraftShape.entries) {
            val faces = GlobeAircraftMesh.of(shape).faces
            assertTrue(faces.size in 40..900, "$shape has ${faces.size} faces")
            assertTrue(faces.all { f -> f.corners.all { abs(it.x) <= 0.75 && abs(it.y) <= 0.75 && abs(it.z) <= 0.5 } }, "$shape is out of proportion")
        }
    }

    /** CPU cost of one moving frame; printed for the qualification record and never asserted, because machines differ. */
    @Test
    fun frameCost() {
        if (System.getenv("TRIPVENTORY_GLOBE_FRAMES").isNullOrBlank()) return
        val phone = GlobeFrames.viewport(390, 560, 2f, top = 132, bottom = 64)
        val scene = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, GlobeRouteKind.RECORDED, GlobeFrames.sun("2025-10-15T19:20:00Z"))
        val at = scene.aircraft!!
        val poses = mapOf(
            "overview" to GlobeCameraPose(at.position, GlobeCameraPose.OVERVIEW_RANGE), "route" to GlobeFrames.fitted(scene, phone),
            "europe" to GlobeCameraPose(GlobeVector.of(50.0, 10.0), 0.5, tiltDegrees = 24.0),
            "chase" to GlobeFraming.chase(at.position, at.headingDegrees, 0.0, GlobeFraming.CHASE_TILT, GlobeFraming.CHASE_RANGE),
        )
        for (shaders in listOf(true, false)) for ((name, pose) in poses.filterKeys { it != "chase" }) for (detail in GlobeDetail.entries) {
            val renderer = GlobeRenderer(GlobeFrames.rings, allowShaders = shaders)
            val projector = GlobePathProjector()
            fun median(n: Int, block: (Int) -> Unit) = List(n) { i -> kotlin.time.measureTime { block(i) }.inWholeMicroseconds / 1000.0 }.drop(n / 3).sorted().let { it[it.size / 2] }
            fun moved(i: Int) = pose.copy(headingDegrees = pose.headingDegrees + i * 0.2)
            val geography = median(24) { i ->
                projector.begin(phone.view(moved(i)))
                val path = androidx.compose.ui.graphics.Path()
                for (ring in GlobeFrames.rings) projector.appendRing(ring, path, path, detail.landTolerancePx)
            }
            val total = median(6) { i -> GlobeFrames.render(scene, moved(i), phone, 2f, detail = detail, renderer = renderer) }
            println("frame-cost shaders=$shaders $name $detail geography=${geography}ms total(cpu raster 780x1120)=${total}ms vertices=${renderer.geographyVertices}")
        }
    }

    /** Pictures for a person to look at; written only when TRIPVENTORY_GLOBE_FRAMES names a folder. */
    @Test
    fun gallery() {
        if (System.getenv("TRIPVENTORY_GLOBE_FRAMES").isNullOrBlank()) return
        val phone = GlobeFrames.viewport(390, 560, 2f, top = 132, bottom = 64)
        val wide = GlobeFrames.viewport(980, 800, 1.5f, top = 70)
        fun both(name: String, scene: GlobeScene) {
            GlobeFrames.save(GlobeFrames.render(scene, GlobeFrames.fitted(scene, phone), phone, 2f), "$name-phone")
            GlobeFrames.save(GlobeFrames.render(scene, GlobeFrames.fitted(scene, wide), wide, 1.5f), "$name-wide")
            val a = scene.aircraft!!
            val chase = GlobeFraming.chase(a.position, a.headingDegrees, 0.0, GlobeFraming.CHASE_TILT, GlobeFraming.CHASE_RANGE)
            GlobeFrames.save(GlobeFrames.render(scene, chase, phone, 2f), "$name-chase-phone")
        }
        both("short", GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.45, sun = GlobeFrames.sun("2025-06-15T09:20:00Z"), labels = "KRK" to "CDG"))
        val atlantic = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, GlobeRouteKind.RECORDED, GlobeFrames.sun("2025-10-15T19:20:00Z"), GlobeAircraftShape.BOEING_787, "LHR" to "JFK")
        both("atlantic", atlantic)
        GlobeFrames.save(GlobeFrames.render(atlantic, GlobeFrames.fitted(atlantic, wide), wide, 1.5f, shaders = false), "atlantic-fallback-wide")
        both("pacific", GlobeFrames.journey(GlobeFrames.AKL, GlobeFrames.LAX, 0.35, GlobeRouteKind.LIVE, GlobeFrames.sun("2025-01-15T05:20:00Z"), GlobeAircraftShape.BOEING_777, "AKL" to "LAX"))
        both("polar", GlobeFrames.journey(GlobeFrames.HEL, GlobeFrames.NRT, 0.5, shape = GlobeAircraftShape.AIRBUS_A350, labels = "HEL" to "NRT"))
    }

    @Test
    fun picturesShowCityLightsOnlyWhereItIsNight() {
        val view = GlobeFrames.viewport(300, 300, 1f)
        val overBenelux = GlobeCameraPose(GlobeVector.of(51.0, 4.6), 0.25)
        fun glow(style: GlobeStyle, sun: String): Double {
            val image = GlobeFrames.render(GlobeScene(subsolarPoint = GlobeFrames.sun(sun)), overBenelux, view, style = style)
            val pixels = org.jetbrains.skia.Bitmap.makeFromImage(image)
            var warm = 0
            for (x in 60 until 240) for (y in 60 until 240) {
                val c = pixels.getColor(x, y)
                val r = c shr 16 and 255; val b = c and 255
                if (r > 150 && r - b > 40) warm++
            }
            return warm / (180.0 * 180.0)
        }
        assertTrue(glow(GlobeStyle.SATELLITE, "2025-01-15T00:30:00Z") > 0.02, "Cities must glow at night")
        assertTrue(glow(GlobeStyle.SATELLITE, "2025-06-15T11:30:00Z") < 0.005, "Cities must not glow at noon")
        assertTrue(glow(GlobeStyle.NIGHT, "2025-06-15T11:30:00Z") > 0.02, "The night style ignores the hour")
        assertTrue(glow(GlobeStyle.ATLAS, "2025-01-15T00:30:00Z") == 0.0, "Atlas stays quiet cartography")
    }

    @Test
    fun imageryGallery() {
        if (System.getenv("TRIPVENTORY_GLOBE_FRAMES").isNullOrBlank()) return
        val phone = GlobeFrames.viewport(390, 560, 2f, top = 132, bottom = 64)
        val wide = GlobeFrames.viewport(980, 800, 1.5f, top = 70)
        val atlantic = GlobeFrames.journey(GlobeFrames.LHR, GlobeFrames.JFK, 0.5, GlobeRouteKind.RECORDED, GlobeFrames.sun("2025-10-15T19:20:00Z"), GlobeAircraftShape.BOEING_787, "LHR" to "JFK")
        val short = GlobeFrames.journey(GlobeFrames.KRK, GlobeFrames.CDG, 0.45, sun = GlobeFrames.sun("2025-06-15T09:20:00Z"), labels = "KRK" to "CDG")
        GlobeFrames.save(GlobeFrames.render(atlantic, GlobeFrames.fitted(atlantic, wide), wide, 1.5f, style = GlobeStyle.SATELLITE), "sat-atlantic-wide")
        GlobeFrames.save(GlobeFrames.render(short, GlobeFrames.fitted(short, phone), phone, 2f, style = GlobeStyle.SATELLITE), "sat-short-phone")
        GlobeFrames.save(GlobeFrames.render(short, GlobeFrames.fitted(short, phone), phone, 2f, style = GlobeStyle.NIGHT), "night-short-phone")
        val a = atlantic.aircraft!!
        val chase = GlobeFraming.chase(a.position, a.headingDegrees, 0.0, GlobeFraming.CHASE_TILT, GlobeFraming.CHASE_RANGE)
        GlobeFrames.save(GlobeFrames.render(atlantic, chase, phone, 2f, style = GlobeStyle.SATELLITE), "sat-chase-phone")
    }
}
