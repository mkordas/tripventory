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
            assertTrue(outline.radial.all { it.isFinite() && it >= 0f }, key)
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
    fun everyTerritoryOfTheMapMakesARing() {
        for (key in rings.keys) assertTrue(outline(key).rings.isNotEmpty(), key)
    }

    @Test
    fun oneRingForEachCountryAtEverySizeAndNothingOverlaps() {
        val order = FingerprintFixtures.world(249)
        for (n in listOf(0, 1, 2, 3, 5, 10, 15, 20, 30, 35, 50, 75, 100, 133, 150, 175, 200, order.size)) {
            val layout = layout(order.take(n))
            assertEquals(n, layout.size)
            assertTrue(layout.art.all(Float::isFinite) && layout.shape.all(Float::isFinite), "$n")
            for (i in 1 until n) for (a in 0 until FingerprintLayer.RIM_SAMPLES) {
                assertTrue(layout.layers[i].rim[a] > layout.layers[i - 1].rim[a], "ring $i crosses the one below it at $a of $n")
            }
            val frame = layout.frame(n.toFloat())
            assertTrue(frame.extent.isFinite() && frame.extent > 0f)
        }
    }

    @Test
    fun theSameHistoryGivesTheSameArtwork() {
        val keys = FingerprintFixtures.world(35)
        val a = layout(keys); val b = layout(keys)
        assertContentEquals(a.art, b.art); assertContentEquals(a.shape, b.shape); assertContentEquals(a.hidden, b.hidden)
    }

    @Test
    fun aNewCountryLeavesEveryEarlierRingWhereItWas() {
        val keys = FingerprintFixtures.world(60)
        val small = layout(keys.take(59)); val large = layout(keys)
        assertContentEquals(small.art, large.art.copyOf(small.art.size))
        assertContentEquals(small.shape, large.shape.copyOf(small.shape.size))
    }

    @Test
    fun anotherOrderOfTheSameCountriesIsAnotherArtwork() {
        val keys = FingerprintFixtures.world(20)
        val a = still(layout(keys), FingerprintPose.of(FingerprintMode.FINGERPRINT, 20)).toPixelMap()
        val b = still(layout(keys.reversed()), FingerprintPose.of(FingerprintMode.FINGERPRINT, 20)).toPixelMap()
        val different = (0 until 240 * 240).count { abs(a[it % 240, it / 240].alpha - b[it % 240, it / 240].alpha) > 0.2f }
        assertTrue(different > 240 * 240 / 12, "$different pixels")
    }

    @Test
    fun everyCountDrawsInBothViewsAndTheFingerprintIsTheSculptureFromAbove() {
        val order = FingerprintFixtures.world(200)
        for (n in listOf(1, 2, 3, 5, 10, 35, 133, 200)) {
            val layout = layout(order.take(n))
            val flat = still(layout, FingerprintPose.of(FingerprintMode.FINGERPRINT, n))
            assertTrue(flat.ink() > 400, "$n")
            assertTrue(still(layout, FingerprintPose.of(FingerprintMode.SCULPTURE, n)).ink() > 400, "$n")
            val nearly = still(layout, FingerprintPose.of(FingerprintMode.FINGERPRINT, n).copy(tilt = 1e-4f)).toPixelMap()
            val exact = flat.toPixelMap()
            val changed = (0 until 240 * 240).count { abs(exact[it % 240, it / 240].alpha - nearly[it % 240, it / 240].alpha) > 0.3f }
            assertTrue(changed < 120, "the first moment of the movement is the still picture ($n: $changed)")
        }
        assertEquals(0, still(layout(emptyList()), FingerprintPose(0f)).ink())
    }

    @Test
    fun touchFindsTheCountryUnderTheFingerInEveryView() {
        val layout = layout(FingerprintFixtures.world(12))
        for (mode in FingerprintMode.entries) {
            val renderer = FingerprintRenderer(layout)
            val view = FingerprintViewport(200f, 200f, 180f)
            renderer.draw(androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400)), FingerprintPose.of(mode, 12), view, pick = true)
            assertEquals(-1, renderer.hit(2f, 2f, 10f))
            // One line crosses every ring, but not every outline.
            val lines = if (mode == FingerprintMode.OUTLINES) (0 until 400 step 8).toList() else listOf(200)
            val found = lines.flatMap { y -> (0 until 400 step 2).map { renderer.hit(it.toFloat(), y.toFloat(), 6f) } }.filter { it >= 0 }.toSet()
            assertTrue(found.size >= 8, "$mode reaches $found")
        }
    }

    @Test
    fun aCountryWithoutAnOutlineStillHasItsRing() {
        val layout = layout(listOf("POL", "NOT_ON_THE_MAP", "DEU"))
        assertEquals(3, layout.size)
        assertEquals(listOf(false, true, false), layout.layers.map { it.outline.approximate })
    }

    @Test
    fun simplificationSavesWorkWithoutLosingRings() {
        val layout = layout(FingerprintFixtures.world(133))
        val renderer = FingerprintRenderer(layout)
        val canvas = androidx.compose.ui.graphics.Canvas(ImageBitmap(400, 400))
        val pose = FingerprintPose.of(FingerprintMode.FINGERPRINT, 133)
        renderer.draw(canvas, pose, FingerprintViewport(200f, 200f, 180f), quality = FingerprintRenderer.REST_QUALITY)
        val rest = renderer.drawnPoints
        renderer.draw(canvas, pose, FingerprintViewport(200f, 200f, 180f), quality = FingerprintRenderer.ECONOMY_QUALITY)
        assertTrue(renderer.drawnPoints < rest * 0.8, "${renderer.drawnPoints} of $rest")
    }

    @Test
    fun theVectorHasOnePathForEachCountryAndIsValidXml() {
        for (n in listOf(1, 3, 40)) {
            val svg = FingerprintVector.svg(layout(FingerprintFixtures.world(n)), "A <&> B", FingerprintMaterial.CHAMPAGNE)
            val document = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(svg.byteInputStream())
            val paths = document.getElementsByTagName("path")
            assertEquals(n, paths.length)
            for (i in 0 until n) {
                val d = paths.item(i).attributes.getNamedItem("d").nodeValue
                assertTrue(d.startsWith("M") && "NaN" !in d && "Infinity" !in d)
                val numbers = Regex("-?\\d+(\\.\\d)?").findAll(d).map { it.value.toFloat() }
                assertTrue(numbers.all { it in -1f..2001f }, "$n: ${numbers.min()}..${numbers.max()}")
            }
        }
    }

    @Test
    fun differentHistoriesAreToldApart() {
        assertNotEquals(layout(FingerprintFixtures.world(15, 1)).art.toList(), layout(FingerprintFixtures.world(15, 2)).art.toList())
    }

    @Test
    fun outlinesKeepEveryCountryAsItIsAndANewCountryMovesNoOther() {
        val keys = FingerprintFixtures.world(60)
        val large = layout(keys); val pile = FingerprintPile(large); val before = FingerprintPile(layout(keys.take(59)))
        for (i in 0 until 59) {
            // One enlargement for the whole outline, and the same proportion to the first country as before.
            assertEquals(before.scale(i, 1f), pile.scale(i, 1f))
            assertTrue(pile.scale(i, 1f) * large.layers[i].outline.reach < pile.scale(i + 1, 1f) * large.layers[i + 1].outline.reach)
        }
        val path = Regex("id=\"country-3\"[^>]* d=\"M([^L]+)L([^L]+)L").find(FingerprintVector.outlines(large, "x", FingerprintMaterial.CHAMPAGNE))!!
        val drawn = path.groupValues.drop(1).flatMap { it.trim().split(' ').map(String::toFloat) }
        val true3 = large.layers[2].outline.rings[0]; val scale = pile.scale(2, pile.extent(60f)) * 950f
        assertEquals((true3[2] - true3[0]) * scale, drawn[2] - drawn[0], 0.11f)
        assertEquals((true3[3] - true3[1]) * scale, drawn[3] - drawn[1], 0.11f)
    }

    @Test
    fun everyCountDrawsAsOutlinesInsideItsFrame() {
        val order = FingerprintFixtures.world(200)
        for (n in listOf(1, 2, 3, 5, 10, 35, 133, 200)) {
            val pixels = still(layout(order.take(n)), FingerprintPose.of(FingerprintMode.OUTLINES, n)).toPixelMap()
            val ink = (0 until 240 * 240).count { pixels[it % 240, it / 240].alpha > 0.2f }
            assertTrue(ink > 400, "$n: $ink")
            assertTrue((0 until 240).all { pixels[it, 0].alpha == 0f && pixels[0, it].alpha == 0f && pixels[it, 239].alpha == 0f && pixels[239, it].alpha == 0f }, "$n is cut off")
        }
    }

    @Test
    fun aRevealBeginsWithTheFormerPictureAndEndsWithTheNewOne() {
        val keys = FingerprintFixtures.world(30)
        for (newcomers in listOf(intArrayOf(29), intArrayOf(2, 3, 9, 17, 28), IntArray(20) { it + 10 })) for (mode in FingerprintMode.entries) {
            val all = layout(keys); val performance = FingerprintPerformance(FingerprintJoin(all, newcomers))
            val home = FingerprintPose.of(mode, 30); val former = layout(keys.filterIndexed { i, _ -> i !in newcomers })
            fun close(expected: ImageBitmap, actual: ImageBitmap, what: String) {
                val a = expected.toPixelMap(); val b = actual.toPixelMap()
                val off = (0 until 240 * 240).count { kotlin.math.abs(a[it % 240, it / 240].alpha - b[it % 240, it / 240].alpha) > 0.1f }
                assertTrue(off < 240 * 240 / 200, "$mode ${newcomers.size} $what: $off pixels differ")
            }
            close(still(former, FingerprintPose.of(mode, former.size)), still(all, performance.before(home)), "before")
            close(still(all, home), still(all, performance.pose(performance.seconds, home)), "after")
        }
    }
}
