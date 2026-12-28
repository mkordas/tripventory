package io.tripventory.compose.fingerprint

import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.registerSkikoComposeImplementation
import androidx.compose.ui.unit.IntSize
import io.tripventory.compose.map.WorldMapRing
import kotlinx.coroutines.test.runTest
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

@OptIn(InternalComposeUiApi::class)
class FingerprintArtworkTest {
    private lateinit var rings: Map<String, List<WorldMapRing>>

    @BeforeTest fun prepare() = runTest {
        registerSkikoComposeImplementation()
        rings = FingerprintRings.load()
    }

    private fun outline(key: String) = FingerprintGeometry.outline(key, rings.getValue(key))
    private fun layout(keys: List<String>) = FingerprintLayout.of(keys.map { k -> rings[k]?.let { FingerprintGeometry.outline(k, it) } ?: FingerprintGeometry.placeholder(k) })
    private fun still(layout: FingerprintLayout, pose: FingerprintPose, side: Int = 240): ImageBitmap = fingerprintStill(layout, pose, IntSize(side, side), 1f)
    private fun ImageBitmap.ink(): Int { val map = toPixelMap(); return (0 until width * height).count { map[it % width, it / width].alpha > 0.1f } }

    @Test
    fun difficultCountriesKeepARecognisableFiniteOutline() {
        val keys = ("RUS CAN GRL CHL NOR JPN IDN PHL NZL FJI KIR MDV SYC SGP MCO MLT VAT GBR FRA ITA ISL GRC MDG AUS LKA CUB ARG ZAF IND THA HRV").split(" ")
        for (key in keys) {
            val outline = outline(key)
            assertFalse(outline.approximate, key)
            assertTrue(outline.rings.isNotEmpty() && outline.rings.all { ring -> ring.size >= 8 && ring.all(Float::isFinite) }, key)
            // Normalised, and no piece is thrown far away by the date line or a remote island.
            assertTrue(outline.reach in 0.5f..30f, "$key reaches ${outline.reach}")
            for (ring in outline.rings) {
                val longest = (0 until ring.size / 2).maxOf { i ->
                    val j = (i + 1) % (ring.size / 2)
                    hypot(ring[2 * i] - ring[2 * j], ring[2 * i + 1] - ring[2 * j + 1])
                }
                assertTrue(longest < maxOf(0.8f, outline.reach * 0.15f), "$key has a chord of $longest")
            }
        }
    }

    @Test
    fun everyTerritoryOfTheMapHasAnOutline() {
        for (key in rings.keys) assertTrue(outline(key).rings.isNotEmpty(), key)
    }

    @Test
    fun theSameHistoryGivesTheSameArtwork() {
        val keys = FingerprintFixtures.world(35)
        val a = layout(keys); val b = layout(keys)
        assertContentEquals(a.shape, b.shape); assertContentEquals(a.seam, b.seam)
    }

    @Test
    fun anotherOrderOfTheSameCountriesIsAnotherArtwork() {
        val keys = FingerprintFixtures.world(20)
        val a = still(layout(keys), FingerprintPose.whole(20)).toPixelMap()
        val b = still(layout(keys.reversed()), FingerprintPose.whole(20)).toPixelMap()
        val different = (0 until 240 * 240).count { abs(a[it % 240, it / 240].alpha - b[it % 240, it / 240].alpha) > 0.2f }
        assertTrue(different > 240 * 240 / 12, "$different pixels")
    }

    @Test
    fun aCountryWithoutAnOutlineStillHasItsPlace() {
        val layout = layout(listOf("POL", "NOT_ON_THE_MAP", "DEU"))
        assertEquals(3, layout.size)
        assertEquals(listOf(false, true, false), layout.layers.map { it.outline.approximate })
    }

    @Test
    fun simplificationSavesWork() {
        val layout = layout(FingerprintFixtures.world(133))
        val renderer = FingerprintRenderer(layout)
        val canvas = androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400))
        val pose = FingerprintPose.whole(133)
        renderer.draw(canvas, pose, FingerprintViewport(200f, 200f, 180f), quality = FingerprintRenderer.REST_QUALITY)
        val rest = renderer.drawnPoints
        renderer.draw(canvas, pose, FingerprintViewport(200f, 200f, 180f), quality = FingerprintRenderer.ECONOMY_QUALITY)
        assertTrue(renderer.drawnPoints < rest * 0.9, "${renderer.drawnPoints} of $rest")
    }

    @Test
    fun differentHistoriesAreToldApart() {
        assertNotEquals(layout(FingerprintFixtures.world(15, 1)).shape.toList(), layout(FingerprintFixtures.world(15, 2)).shape.toList())
    }

    private fun close(expected: ImageBitmap, actual: ImageBitmap, what: String) {
        val a = expected.toPixelMap(); val b = actual.toPixelMap()
        val off = (0 until 240 * 240).count { abs(a[it % 240, it / 240].alpha - b[it % 240, it / 240].alpha) > 0.1f }
        assertTrue(off < 240 * 240 / 200, "$what: $off pixels differ")
    }

    @Test
    fun everyCountryKeepsItsTrueOutlineAndANewOneMovesNoOther() {
        val keys = FingerprintFixtures.world(60)
        val large = layout(keys); val before = layout(keys.take(59))
        assertContentEquals(before.shape, large.shape.copyOf(before.shape.size))
        for (layer in large.layers) {
            val o = layer.outline
            o.rings.forEachIndexed { r, ring ->
                for (i in ring.indices step 2) {
                    // Moved to the middle and enlarged as a whole; nothing else.
                    val v = layer.contours[r].first + i / 2
                    assertEquals((ring[i] - o.middleX) / o.reach, large.shape[2 * v], 1e-5f)
                    assertEquals((ring[i + 1] - o.middleY) / o.reach, large.shape[2 * v + 1], 1e-5f)
                }
            }
        }
        for (i in 1 until 249) assertTrue(FingerprintLayout.size(i.toFloat()) > FingerprintLayout.size(i - 1f))
    }

    @Test
    fun everyCountDrawsInsideItsFrameFromAboveAndFromTheSide() {
        val order = FingerprintFixtures.world(200)
        for (n in listOf(1, 2, 3, 5, 10, 35, 133, 200)) for (tilt in listOf(0f, FingerprintPose.SIDE)) {
            val pixels = still(layout(order.take(n)), FingerprintPose.whole(n).copy(tilt = tilt)).toPixelMap()
            val ink = (0 until 240 * 240).count { pixels[it % 240, it / 240].alpha > 0.2f }
            assertTrue(ink > 400, "$n: $ink")
            assertTrue((0 until 240).all { pixels[it, 0].alpha == 0f && pixels[0, it].alpha == 0f && pixels[it, 239].alpha == 0f && pixels[239, it].alpha == 0f }, "$n is cut off")
        }
        assertEquals(0, still(layout(emptyList()), FingerprintPose(0f)).ink())
    }

    @Test
    fun touchFindsTheCountryUnderTheFinger() {
        val renderer = FingerprintRenderer(layout(FingerprintFixtures.world(12)))
        for (tilt in listOf(0f, FingerprintPose.SIDE)) {
            renderer.draw(androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400)), FingerprintPose.whole(12).copy(tilt = tilt), FingerprintViewport(200f, 200f, 180f), pick = true)
            assertEquals(-1, renderer.hit(2f, 2f, 10f))
            val found = (0 until 400 step 8).flatMap { y -> (0 until 400 step 2).map { renderer.hit(it.toFloat(), y.toFloat(), 6f) } }.filter { it >= 0 }.toSet()
            assertTrue(found.size >= 10, "$found")
        }
    }

    @Test
    fun theVectorHasOneTruePathForEachCountryAndIsValidXml() {
        for (n in listOf(1, 3, 40)) {
            val layout = layout(FingerprintFixtures.world(n))
            val svg = FingerprintVector.svg(layout, "A <&> B", FingerprintMaterial.CHAMPAGNE)
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream())
            val paths = document.getElementsByTagName("path")
            assertEquals(n, paths.length)
            for (i in 0 until n) {
                val d = paths.item(i).attributes.getNamedItem("d").nodeValue
                assertTrue(d.startsWith("M") && "NaN" !in d && "Infinity" !in d)
                val numbers = Regex("-?\\d+(\\.\\d)?").findAll(d).map { it.value.toFloat() }.toList()
                assertTrue(numbers.all { it in -1f..2001f }, "$n: ${numbers.min()}..${numbers.max()}")
                val ring = layout.layers[i].outline.rings[0]
                val scale = FingerprintLayout.size(i.toFloat()) / layout.extent(n.toFloat()) * 950f / layout.layers[i].outline.reach
                assertEquals((ring[2] - ring[0]) * scale, numbers[2] - numbers[0], 0.11f)
                assertEquals((ring[3] - ring[1]) * scale, numbers[3] - numbers[1], 0.11f)
            }
        }
    }

    @Test
    fun aRevealBeginsWithTheFormerPictureAndEndsWithTheNewOne() {
        val keys = FingerprintFixtures.world(30); val all = layout(keys)
        for (newcomers in listOf(intArrayOf(29), intArrayOf(4), intArrayOf(2, 3, 9, 17, 28), IntArray(20) { it + 10 })) for (tilt in listOf(0f, FingerprintPose.SIDE)) {
            val performance = FingerprintPerformance(FingerprintJoin(30, newcomers))
            val home = FingerprintPose.whole(30).copy(tilt = tilt); val former = layout(keys.filterIndexed { i, _ -> i !in newcomers })
            close(still(former, home.copy(count = former.size.toFloat())), still(all, performance.before(home)), "before ${newcomers.size} at $tilt")
            close(still(all, home), still(all, performance.pose(performance.seconds, home)), "after ${newcomers.size} at $tilt")
        }
    }

    @Test
    fun aNewcomerLandsBetweenItsTrueNeighbours() {
        val layout = layout(FingerprintFixtures.world(12)); val renderer = FingerprintRenderer(layout)
        val performance = FingerprintPerformance(FingerprintJoin(12, intArrayOf(5)))
        val landed = performance.pose(performance.contact, FingerprintPose.whole(12))
        assertTrue(landed.tilt > 0.9f, "the camera looks from the side while it lands")
        fun middle(layer: Int): Float {
            renderer.draw(androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400)), landed, FingerprintViewport(200f, 200f, 180f), pick = true)
            return renderer.middle(layer)
        }
        // A higher storey is higher on the screen.
        val storeys = (0 until 12).map(::middle)
        assertEquals(storeys.sorted(), storeys)
    }

    @Test
    fun theStackOpensAWideGapForANewcomerAndFoldsAgain() {
        val join = FingerprintJoin(40, intArrayOf(20))
        fun tower(at: Float) = FingerprintArrival.pose(join, at, FingerprintPose.whole(40)).let { FingerprintTower(it.arrival!!, it.count) }
        val landing = tower(join.contact).height
        val ordinary = landing[4] - landing[5]
        assertTrue(landing[19] - landing[21] > ordinary * 12, "${landing[19] - landing[21]} against $ordinary")
        assertEquals((landing[19] + landing[21]) / 2, landing[20], 0.03f)
        val end = tower(join.seconds)
        for (i in 0 until 40) { assertEquals(i.toFloat(), end.place[i], 1e-3f); assertEquals(FingerprintLayout.height(i.toFloat(), 40f), end.height[i], 1e-3f) }
    }

    @Test
    fun aNewcomerTravelsToItsPlaceWithoutAJump() {
        val layout = layout(FingerprintFixtures.world(41)); val renderer = FingerprintRenderer(layout); val canvas = androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400))
        for (newcomers in listOf(intArrayOf(40), intArrayOf(10), IntArray(5) { 4 + it * 8 })) {
            val performance = FingerprintPerformance(FingerprintJoin(41, newcomers)); val last = FloatArray(41) { Float.NaN }
            for (frame in 0..(performance.seconds * 60).toInt()) {
                renderer.draw(canvas, performance.pose(frame / 60f, FingerprintPose.whole(41)), FingerprintViewport(200f, 200f, 180f), pick = true)
                for (layer in 0 until 41) {
                    val now = renderer.middle(layer)
                    if (!now.isNaN() && !last[layer].isNaN()) assertTrue(abs(now - last[layer]) < 9f, "layer $layer jumps ${now - last[layer]} of 400 at frame $frame")
                    last[layer] = now
                }
            }
        }
    }

    @Test
    fun nothingLeavesTheFrameDuringAReveal() {
        for ((total, newcomers) in listOf(41 to intArrayOf(40), 41 to intArrayOf(10), 4 to intArrayOf(1, 3), 41 to IntArray(5) { 4 + it * 8 }, 60 to IntArray(20) { it * 3 })) {
            val layout = layout(FingerprintFixtures.world(total)); val performance = FingerprintPerformance(FingerprintJoin(total, newcomers))
            for (i in 0..24) {
                val pixels = still(layout, performance.pose(performance.seconds * i / 24, FingerprintPose.whole(total))).toPixelMap()
                val cut = (0 until 240).count { pixels[it, 0].alpha > 0f || pixels[0, it].alpha > 0f || pixels[it, 239].alpha > 0f || pixels[239, it].alpha > 0f }
                assertEquals(0, cut, "${newcomers.size} of $total at $i of 24")
            }
        }
    }
}
