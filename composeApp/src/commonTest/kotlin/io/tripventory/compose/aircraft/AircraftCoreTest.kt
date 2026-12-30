package io.tripventory.compose.aircraft

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.measureTime

/** The parts without files or Compose, on every platform: the same rows must give an aircraft that can be drawn. */
class AircraftCoreTest {
    private val airframe = AircraftAirframe.parse(
        "t1\t\tT1\tlen=37.57 span=34.1 w=3.95 h=4.14 wing=0.325 cr=6.3 ck=3.9 ct=1.5 fh=5.9 fr=6.0 ft=1.9 fs=40 tip=sharklet tiph=2.4 dorsal=2.2,0.7 eng=wing,0.337,2.35,4.7,0.66,0.70 doors=0.133,0.83",
    ).getValue("t1")
    private val livery = LiveryLanguage.parse("test", null, LiveryFidelity.NEUTRAL, "base FFFFFF; tail C01020; r:aft C01020 -0.66 -0.55; engine C01020; tip C01020; f:band 102080 -0.3 0.05")

    private fun picture(detail: Int, width: Int, height: Int, samples: Int, yaw: Float = 27f, raster: AircraftRasterizer = AircraftRasterizer()): IntArray {
        val paint = AircraftPaint(AircraftGeometry.build(airframe, detail), livery, emptyList(), emptyList())
        val view = AircraftView.orbit(yaw, 11f)
        return IntArray(width * height).also { raster.draw(paint, view, raster.fit(paint.mesh, view, width, height), it, width, height, samples) }
    }

    @Test
    fun anAircraftIsOpaqueInsideAndTransparentOutside() {
        for (detail in 0..3) {
            val pixels = picture(detail, 200, 96, 2)
            assertEquals(0, pixels[0])
            assertTrue(pixels.count { it ushr 24 == 255 } > 1_500, "Detail $detail")
            assertTrue(pixels.any { (it shr 16 and 255) > 120 && (it and 255) < 70 && it ushr 24 == 255 }, "The red tail is missing at detail $detail")
            assertContentEquals(pixels, picture(detail, 200, 96, 2))
        }
    }

    /** Printed for the qualification record and never asserted, because machines differ. */
    @Test
    fun cost() {
        val raster = AircraftRasterizer()
        for ((width, height, samples) in listOf(Triple(472, 224, 2), Triple(620, 302, 1), Triple(140, 140, 2))) {
            val times = List(24) { i -> measureTime { picture(2, width, height, samples, 27f + i, raster) }.inWholeMicroseconds / 1000.0 }.drop(8).sorted()
            println("aircraft-cost ${width}x$height samples=$samples median=${times[times.size / 2]}ms worst=${times.last()}ms")
        }
    }
}
